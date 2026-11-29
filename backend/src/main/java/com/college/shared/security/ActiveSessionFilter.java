package com.college.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

/**
 * Ends authenticated sessions whose account is no longer active, or which predate the last password change,
 * so suspension and password resets take effect on the next request.
 */
@Component
public class ActiveSessionFilter extends OncePerRequestFilter {

    private final JdbcTemplate jdbc;

    public ActiveSessionFilter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AppUserDetails principal) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "select status, password_changed_at from users where id = ?", principal.getId());
            boolean valid = !rows.isEmpty() && "ACTIVE".equals(rows.get(0).get("status"));
            HttpSession session = request.getSession(false);
            if (valid && session != null && rows.get(0).get("password_changed_at") instanceof Timestamp changed) {
                // Allow a small skew: the session that performed the change is re-issued at that moment.
                valid = session.getCreationTime() + 2000 >= changed.getTime();
            }
            if (!valid) {
                SecurityContextHolder.clearContext();
                if (session != null) session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }
}
