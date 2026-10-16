package com.college.demo;

import com.college.shared.config.AppProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Small JDBC helpers for synthetic demo data. */
@Component
public class SeedSupport {

    public static final String DOMAIN = "college.example";

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final AppProperties props;
    private String passwordHash;

    public SeedSupport(JdbcTemplate jdbc, PasswordEncoder encoder, AppProperties props) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.props = props;
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    public Timestamp now() {
        return Timestamp.from(Instant.now());
    }

    public LocalDate today() {
        return LocalDate.now(props.zone());
    }

    private String hash() {
        if (passwordHash == null) passwordHash = encoder.encode(props.demo().password());
        return passwordHash;
    }

    /** Creates an active, verified demo user (or returns the existing id). */
    public UUID user(String localPart, String name) {
        String email = localPart + "@" + DOMAIN;
        List<UUID> existing = jdbc.queryForList("select id from users where lower(email) = ?", UUID.class, email);
        if (!existing.isEmpty()) return existing.get(0);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users (id, email, display_name, phone, password_hash, status, email_verified, created_at, updated_at, password_changed_at)
                values (?, ?, ?, ?, ?, 'ACTIVE', true, ?, ?, ?)
                """, id, email, name, "+91-90000-" + String.format("%05d", Math.abs(email.hashCode()) % 100000), hash(),
                now(), now(), Timestamp.from(Instant.now().minusSeconds(86400)));
        return id;
    }

    public void grant(UUID userId, String roleCode, UUID departmentId) {
        UUID roleId = jdbc.queryForObject("select id from roles where code = ?", UUID.class, roleCode);
        jdbc.update("""
                insert into user_roles (id, user_id, role_id, department_id, valid_from, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), userId, roleId, departmentId, today().minusYears(1), now(), now());
    }

    public UUID id(String sql, Object... args) {
        return jdbc.queryForObject(sql, UUID.class, args);
    }

    public UUID dept(String code) {
        return id("select id from departments where code = ?", code);
    }

    public UUID userByEmail(String localPart) {
        return id("select id from users where email = ?", localPart + "@" + DOMAIN);
    }
}
