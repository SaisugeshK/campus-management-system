package com.college.identity.web;

import com.college.identity.service.AuthService;
import com.college.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final String MFA_PENDING_USER = "MFA_PENDING_USER";
    private static final String MFA_PENDING_UNTIL = "MFA_PENDING_UNTIL";

    public record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {
    }

    public record OtpRequest(@NotBlank @Size(max = 12) String code) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record ResetRequest(@NotBlank @Size(max = 200) String token, @NotBlank @Size(max = 128) String password) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                        @NotBlank @Size(max = 128) String newPassword) {
    }

    public record TokenRequest(@NotBlank @Size(max = 200) String token) {
    }

    public record LoginResponse(boolean mfaRequired, AuthService.Me me) {
    }

    private final AuthService auth;
    private final SecurityContextRepository contextRepository;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthController(AuthService auth, SecurityContextRepository contextRepository,
                          CsrfTokenRepository csrfTokenRepository) {
        this.auth = auth;
        this.contextRepository = contextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    /** Returns the CSRF token (also set as the XSRF-TOKEN cookie) that the SPA echoes in X-XSRF-TOKEN. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
                               HttpServletResponse response) {
        AuthService.LoginOutcome outcome = auth.login(body.email(), body.password(), request.getRemoteAddr(),
                request.getHeader("User-Agent"));
        if (outcome.mfaRequired()) {
            HttpSession session = request.getSession(true);
            session.setAttribute(MFA_PENDING_USER, outcome.userId());
            session.setAttribute(MFA_PENDING_UNTIL, Instant.now().plusSeconds(600));
            return new LoginResponse(true, null);
        }
        establishSession(outcome.authentication(), request, response);
        return new LoginResponse(false, auth.me());
    }

    @PostMapping("/login/otp")
    public LoginResponse loginOtp(@Valid @RequestBody OtpRequest body, HttpServletRequest request,
                                  HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(MFA_PENDING_USER) instanceof UUID userId)
                || !(session.getAttribute(MFA_PENDING_UNTIL) instanceof Instant until) || Instant.now().isAfter(until)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "mfa_expired", "Sign-in expired. Start again.");
        }
        Authentication authentication = auth.verifyOtp(userId, body.code(), request.getRemoteAddr(),
                request.getHeader("User-Agent"));
        session.removeAttribute(MFA_PENDING_USER);
        session.removeAttribute(MFA_PENDING_UNTIL);
        establishSession(authentication, request, response);
        return new LoginResponse(false, auth.me());
    }

    private void establishSession(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        // Session fixation protection: rotate any pre-existing session id at the authentication boundary.
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        // Rotate the CSRF token as well; the SPA fetches a fresh one after login.
        csrfTokenRepository.saveToken(null, request, response);
    }

    @GetMapping("/me")
    public AuthService.Me me() {
        return auth.me();
    }

    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> requestReset(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        auth.requestPasswordReset(body.email(), request.getRemoteAddr());
        return Map.of("message", "If an active account exists for that email, a reset link has been sent.");
    }

    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmReset(@Valid @RequestBody ResetRequest body) {
        auth.resetPassword(body.token(), body.password());
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@Valid @RequestBody ChangePasswordRequest body) {
        auth.changePassword(body.currentPassword(), body.newPassword());
    }

    @GetMapping("/invitations")
    public AuthService.InvitationInfo invitation(@RequestParam String token) {
        return auth.invitationInfo(token);
    }

    @PostMapping("/invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void acceptInvitation(@Valid @RequestBody ResetRequest body) {
        auth.acceptInvitation(body.token(), body.password());
    }

    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyEmail(@Valid @RequestBody TokenRequest body) {
        auth.verifyEmail(body.token());
    }

    @PostMapping("/verify-email/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void sendVerification() {
        auth.sendVerification();
    }
}
