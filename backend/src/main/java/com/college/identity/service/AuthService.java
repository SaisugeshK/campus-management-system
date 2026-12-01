package com.college.identity.service;

import com.college.identity.domain.AuthToken;
import com.college.identity.domain.LoginEvent;
import com.college.identity.domain.LoginEventRepository;
import com.college.identity.domain.User;
import com.college.identity.domain.UserRepository;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.security.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class AuthService {

    public record RoleView(String code, String name, UUID departmentId, String departmentName) {
    }

    public record Me(UUID id, String email, String displayName, String phone, String timezone, boolean emailVerified,
                     List<RoleView> roles, List<String> permissions, Map<String, Object> links,
                     String environment, String institutionTimezone, String currency) {
    }

    public record LoginOutcome(Authentication authentication, UUID userId, boolean mfaRequired) {
    }

    private final AuthenticationManager authenticationManager;
    private final UserRepository users;
    private final LoginEventRepository loginEvents;
    private final TokenService tokens;
    private final PasswordEncoder encoder;
    private final NotificationService notifications;
    private final AuditService audit;
    private final CurrentUser currentUser;
    private final RateLimiter rateLimiter;
    private final AppProperties props;
    private final JdbcTemplate jdbc;
    private final List<MeContributor> contributors;
    private final UserDetailsService userDetailsService;

    /** Sign-in attempts allowed per client address in 15 minutes; raised only on dedicated load-test environments. */
    @org.springframework.beans.factory.annotation.Value("${app.security.login-ip-limit:60}")
    private int loginIpLimit = 60;

    public AuthService(AuthenticationManager authenticationManager, UserRepository users,
                       LoginEventRepository loginEvents, TokenService tokens, PasswordEncoder encoder,
                       NotificationService notifications, AuditService audit, CurrentUser currentUser,
                       RateLimiter rateLimiter, AppProperties props, JdbcTemplate jdbc, List<MeContributor> contributors,
                       UserDetailsService userDetailsService) {
        this.userDetailsService = userDetailsService;
        this.authenticationManager = authenticationManager;
        this.users = users;
        this.loginEvents = loginEvents;
        this.tokens = tokens;
        this.encoder = encoder;
        this.notifications = notifications;
        this.audit = audit;
        this.currentUser = currentUser;
        this.rateLimiter = rateLimiter;
        this.props = props;
        this.jdbc = jdbc;
        this.contributors = contributors;
    }

    /**
     * Verifies credentials. Failures always produce the same generic message. Repeated failures for one email
     * within the configured window lock further attempts for that window.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public LoginOutcome login(String email, String password, String ip, String userAgent) {
        String normalized = User.normalizeEmail(email);
        rateLimiter.hit("login-ip:" + ip, loginIpLimit, Duration.ofMinutes(15));
        Instant since = Instant.now().minus(Duration.ofMinutes(props.security().loginWindowMinutes()));
        if (loginEvents.countRecentFailures(normalized, since) >= props.security().loginMaxFailures()) {
            recordLogin(null, normalized, false, "locked", ip, userAgent);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                    "Too many failed attempts. Try again later or reset your password.");
        }
        Authentication auth;
        try {
            auth = authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(normalized, password));
        } catch (AuthenticationException ex) {
            UUID uid = users.findByEmailIgnoreCase(normalized).map(User::getId).orElse(null);
            recordLogin(uid, normalized, false, ex.getClass().getSimpleName(), ip, userAgent);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Invalid email or password");
        }
        User user = users.findByEmailIgnoreCase(normalized).orElseThrow();
        if (user.isMfaRequired()) {
            String otp = tokens.issue(user.getId(), AuthToken.Purpose.EMAIL_OTP, Duration.ofMinutes(10));
            notifications.email(user.getEmail(), "Your sign-in code",
                    "Your one-time sign-in code is " + otp + ". It expires in 10 minutes. "
                            + "If you did not try to sign in, change your password.");
            recordLogin(user.getId(), normalized, true, "password_ok_mfa_pending", ip, userAgent);
            return new LoginOutcome(null, user.getId(), true);
        }
        completeLogin(user, ip, userAgent);
        return new LoginOutcome(auth, user.getId(), false);
    }

    /** Second factor for accounts with MFA required. */
    @Transactional(noRollbackFor = ApiException.class)
    public Authentication verifyOtp(UUID pendingUserId, String code, String ip, String userAgent) {
        rateLimiter.hit("otp:" + pendingUserId, 5, Duration.ofMinutes(10));
        User user = users.findById(pendingUserId).orElseThrow(() -> ApiException.notFound("User"));
        if (user.getStatus() != User.Status.ACTIVE || !tokens.consumeOtp(pendingUserId, code)) {
            recordLogin(pendingUserId, user.getEmail(), false, "bad_otp", ip, userAgent);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_code", "Invalid or expired code");
        }
        completeLogin(user, ip, userAgent);
        UserDetails details = userDetailsService.loadUserByUsername(user.getEmail());
        return UsernamePasswordAuthenticationToken.authenticated(details, null, details.getAuthorities());
    }

    private void completeLogin(User user, String ip, String userAgent) {
        // A plain update without the optimistic version: two sign-ins to the same account at the same moment (two
        // devices, or a shared office account) must not fail each other with a conflict.
        jdbc.update("update users set last_login_at = now() where id = ?", user.getId());
        recordLogin(user.getId(), user.getEmail(), true, null, ip, userAgent);
        audit.recordAs(user.getId(), "auth.login", "User", user.getId(), "Signed in");
    }

    /** Runs inside login's transaction, which does not roll back on authentication failures. */
    private void recordLogin(UUID userId, String email, boolean success, String reason, String ip, String ua) {
        LoginEvent e = new LoginEvent();
        e.setUserId(userId);
        e.setEmail(email == null ? "" : email);
        e.setSuccess(success);
        e.setReason(reason);
        e.setIpAddress(ip);
        e.setUserAgent(ua == null ? null : ua.substring(0, Math.min(300, ua.length())));
        loginEvents.save(e);
    }

    @Transactional(readOnly = true)
    public Me me() {
        AuthContext ctx = currentUser.get();
        User u = users.findById(ctx.userId()).orElseThrow(() -> ApiException.notFound("User"));
        List<RoleView> roles = jdbc.query("""
                select r.code, r.name, ur.department_id, d.name as dept
                from user_roles ur join roles r on r.id = ur.role_id
                left join departments d on d.id = ur.department_id
                where ur.user_id = ? and ur.revoked_at is null and ur.valid_from <= current_date
                  and (ur.valid_to is null or ur.valid_to >= current_date)
                order by r.code
                """, (rs, i) -> new RoleView(rs.getString(1), rs.getString(2), (UUID) rs.getObject(3), rs.getString(4)),
                u.getId());
        Map<String, Object> links = new LinkedHashMap<>();
        for (MeContributor c : contributors) c.contribute(u.getId(), links);
        return new Me(u.getId(), u.getEmail(), u.getDisplayName(), u.getPhone(), u.getTimezone(), u.isEmailVerified(),
                roles, new ArrayList<>(new TreeSet<>(ctx.permissions())), links, props.environment(),
                props.timezone(), props.currency());
    }

    /** Always succeeds from the caller's perspective so the response never reveals whether an account exists. */
    @Transactional
    public void requestPasswordReset(String email, String ip) {
        rateLimiter.hit("reset-ip:" + ip, 10, Duration.ofMinutes(15));
        rateLimiter.hit("reset-email:" + User.normalizeEmail(email), 3, Duration.ofMinutes(15));
        Optional<User> found = users.findByEmailIgnoreCase(User.normalizeEmail(email));
        if (found.isEmpty() || found.get().getStatus() != User.Status.ACTIVE) return;
        User u = found.get();
        String token = tokens.issue(u.getId(), AuthToken.Purpose.PASSWORD_RESET,
                Duration.ofMinutes(props.security().resetTokenMinutes()));
        notifications.email(u.getEmail(), "Reset your password",
                "A password reset was requested for your account.\n\nOpen this link within "
                        + props.security().resetTokenMinutes() + " minutes to choose a new password:\n"
                        + props.baseUrl() + "/reset-password?token=" + token
                        + "\n\nIf you did not request this, you can ignore this email.");
        audit.recordAs(u.getId(), "auth.password_reset_requested", "User", u.getId(), "Password reset requested");
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        UUID userId = tokens.consume(token, AuthToken.Purpose.PASSWORD_RESET)
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This link is invalid or has expired"));
        User u = users.findById(userId).orElseThrow();
        PasswordPolicy.validate(newPassword, u.getEmail());
        setPassword(u, newPassword);
        audit.recordAs(u.getId(), "auth.password_reset", "User", u.getId(), "Password reset via email link");
        notifications.email(u.getEmail(), "Your password was changed",
                "Your password was just reset. If this wasn't you, contact the college administrator immediately.");
    }

    @Transactional
    public void changePassword(String current, String newPassword) {
        User u = users.findById(currentUser.id()).orElseThrow();
        if (u.getPasswordHash() == null || !encoder.matches(current, u.getPasswordHash())) {
            throw ApiException.badRequest("invalid_credentials", "Current password is incorrect");
        }
        PasswordPolicy.validate(newPassword, u.getEmail());
        setPassword(u, newPassword);
        audit.record("auth.password_changed", "User", u.getId(), "Password changed");
    }

    public record InvitationInfo(String email, String displayName) {
    }

    @Transactional(readOnly = true)
    public InvitationInfo invitationInfo(String token) {
        UUID id = tokens.peek(token, AuthToken.Purpose.INVITATION)
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This invitation is invalid or has expired"));
        User u = users.findById(id).orElseThrow();
        return new InvitationInfo(u.getEmail(), u.getDisplayName());
    }

    @Transactional
    public void acceptInvitation(String token, String password) {
        UUID id = tokens.peek(token, AuthToken.Purpose.INVITATION)
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This invitation is invalid or has expired"));
        User u = users.findById(id).orElseThrow();
        PasswordPolicy.validate(password, u.getEmail());
        tokens.consume(token, AuthToken.Purpose.INVITATION)
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This invitation is invalid or has expired"));
        if (u.getStatus() == User.Status.SUSPENDED || u.getStatus() == User.Status.DEACTIVATED) {
            throw ApiException.rule("account_inactive", "This account is not active");
        }
        setPassword(u, password);
        u.setStatus(User.Status.ACTIVE);
        u.setEmailVerified(true); // the token proves control of the mailbox
        users.save(u);
        audit.recordAs(u.getId(), "auth.invitation_accepted", "User", u.getId(), "Invitation accepted");
    }

    @Transactional
    public void verifyEmail(String token) {
        UUID id = tokens.consume(token, AuthToken.Purpose.VERIFY_EMAIL)
                .orElseThrow(() -> ApiException.badRequest("invalid_token", "This link is invalid or has expired"));
        User u = users.findById(id).orElseThrow();
        u.setEmailVerified(true);
        users.save(u);
        audit.recordAs(u.getId(), "auth.email_verified", "User", u.getId(), "Email verified");
    }

    @Transactional
    public void sendVerification() {
        User u = users.findById(currentUser.id()).orElseThrow();
        if (u.isEmailVerified()) return;
        rateLimiter.hit("verify:" + u.getId(), 3, Duration.ofHours(1));
        String token = tokens.issue(u.getId(), AuthToken.Purpose.VERIFY_EMAIL, Duration.ofDays(2));
        notifications.email(u.getEmail(), "Verify your email address",
                "Confirm your email address by opening:\n" + props.baseUrl() + "/verify-email?token=" + token);
    }

    /** Sends (or re-sends) an invitation email. Used by user administration and admissions enrollment. */
    @Transactional
    public void sendInvitation(User u) {
        if (u.getStatus() != User.Status.INVITED) {
            throw ApiException.rule("not_invited", "Only invited accounts can receive an invitation");
        }
        String token = tokens.issue(u.getId(), AuthToken.Purpose.INVITATION,
                Duration.ofDays(props.security().invitationDays()));
        notifications.email(u.getEmail(), "You're invited to the College Portal",
                "Hello " + u.getDisplayName() + ",\n\nAn account has been created for you. Set your password within "
                        + props.security().invitationDays() + " days:\n" + props.baseUrl() + "/accept-invitation?token=" + token);
    }

    private void setPassword(User u, String raw) {
        u.setPasswordHash(encoder.encode(raw));
        u.setPasswordChangedAt(Instant.now());
        users.save(u);
    }
}
