package com.college.shared.security;

import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves the {@link AuthContext} for the authenticated principal, cached for the duration of a web request.
 * Services perform all authorization through this component (default deny).
 */
@Component
public class CurrentUser {

    private static final String CACHE_ATTR = CurrentUser.class.getName() + ".ctx";

    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public CurrentUser(JdbcTemplate jdbc, AppProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    public Optional<UUID> findId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AppUserDetails p) {
            return Optional.of(p.getId());
        }
        return Optional.empty();
    }

    public UUID id() {
        return findId().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in required"));
    }

    public AuthContext get() {
        UUID userId = id();
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null) {
            Object cached = attrs.getAttribute(CACHE_ATTR, RequestAttributes.SCOPE_REQUEST);
            if (cached instanceof AuthContext ctx && ctx.userId().equals(userId)) return ctx;
        }
        AuthContext ctx = load(userId);
        if (attrs != null) attrs.setAttribute(CACHE_ATTR, ctx, RequestAttributes.SCOPE_REQUEST);
        return ctx;
    }

    /** Drops the per-request cache, e.g. after the user's own roles change. */
    public void evict() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null) attrs.removeAttribute(CACHE_ATTR, RequestAttributes.SCOPE_REQUEST);
    }

    public AuthContext load(UUID userId) {
        List<Map<String, Object>> user = jdbc.queryForList("select email, display_name from users where id = ?", userId);
        if (user.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in required");
        }
        LocalDate today = LocalDate.now(props.zone());
        Map<UUID, MutableGrant> grants = new LinkedHashMap<>();
        jdbc.query("""
                select ur.id, r.code, ur.department_id, rp.permission_key
                from user_roles ur
                join roles r on r.id = ur.role_id
                left join role_permissions rp on rp.role_id = r.id
                where ur.user_id = ? and ur.revoked_at is null
                  and ur.valid_from <= ? and (ur.valid_to is null or ur.valid_to >= ?)
                """, rs -> {
            UUID key = (UUID) rs.getObject(1);
            MutableGrant g = grants.get(key);
            if (g == null) {
                g = new MutableGrant(rs.getString(2), (UUID) rs.getObject(3));
                grants.put(key, g);
            }
            String perm = rs.getString(4);
            if (perm != null) g.permissions.add(perm);
        }, userId, today, today);
        List<AuthContext.Grant> list = new ArrayList<>();
        grants.values().forEach(g -> list.add(new AuthContext.Grant(g.role, g.dept, Set.copyOf(g.permissions))));
        return new AuthContext(userId, (String) user.get(0).get("email"), (String) user.get(0).get("display_name"),
                List.copyOf(list));
    }

    // ------------------------------------------------------------------ assertion helpers

    public AuthContext require(String permission) {
        AuthContext ctx = get();
        if (!ctx.has(permission)) throw ApiException.forbidden("Missing permission " + permission);
        return ctx;
    }

    public AuthContext requireInDepartment(String permission, UUID departmentId) {
        AuthContext ctx = get();
        if (!ctx.hasInDepartment(permission, departmentId)) {
            throw ApiException.forbidden("Missing permission " + permission + " for this department");
        }
        return ctx;
    }

    public AuthContext requireAny(String... permissions) {
        AuthContext ctx = get();
        for (String p : permissions) if (ctx.has(p)) return ctx;
        throw ApiException.forbidden("Missing permission");
    }

    public AuthContext requireSelfOr(UUID ownerId, String permission) {
        AuthContext ctx = get();
        if (!Objects.equals(ctx.userId(), ownerId) && !ctx.has(permission)) {
            throw ApiException.forbidden("Not allowed to access another user's record");
        }
        return ctx;
    }

    private static final class MutableGrant {
        final String role;
        final UUID dept;
        final Set<String> permissions = new HashSet<>();

        MutableGrant(String role, UUID dept) {
            this.role = role;
            this.dept = dept;
        }
    }
}
