package com.college.shared.policy;

import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Institutional policy values (attendance thresholds, approval limits...) with a short in-memory cache. */
@Service
public class PolicyService {

    public record Setting(String key, String value, String valueType, String description, Instant updatedAt) {
    }

    private static final long TTL_MS = 30_000;

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private volatile long loadedAt;

    public PolicyService(JdbcTemplate jdbc, CurrentUser currentUser, AuditService audit) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    public String get(String key, String fallback) {
        if (System.currentTimeMillis() - loadedAt > TTL_MS) reload();
        return cache.getOrDefault(key, fallback);
    }

    public int getInt(String key, int fallback) {
        return Integer.parseInt(get(key, String.valueOf(fallback)).trim());
    }

    public BigDecimal getDecimal(String key, String fallback) {
        return new BigDecimal(get(key, fallback).trim());
    }

    public boolean getBool(String key, boolean fallback) {
        return Boolean.parseBoolean(get(key, String.valueOf(fallback)).trim());
    }

    public List<Setting> list() {
        return jdbc.query("select key, value, value_type, description, updated_at from policy_settings order by key",
                (rs, i) -> new Setting(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant()));
    }

    @Transactional
    public Setting update(String key, String value) {
        currentUser.require("settings.manage");
        List<String> types = jdbc.queryForList("select value_type from policy_settings where key = ?", String.class, key);
        if (types.isEmpty()) throw ApiException.notFound("Setting");
        validate(types.get(0), value);
        String old = get(key, null);
        jdbc.update("update policy_settings set value = ?, updated_at = ?, updated_by = ? where key = ?",
                value.trim(), Timestamp.from(Instant.now()), currentUser.id(), key);
        audit.record("settings.update", "PolicySetting", key, key + " changed", Map.of("from", String.valueOf(old), "to", value));
        reload();
        return list().stream().filter(s -> s.key().equals(key)).findFirst().orElseThrow();
    }

    private static void validate(String type, String value) {
        if (value == null || value.isBlank()) throw ApiException.badRequest("invalid_value", "Value is required");
        try {
            switch (type) {
                case "INT" -> Integer.parseInt(value.trim());
                case "DECIMAL" -> new BigDecimal(value.trim());
                case "BOOLEAN" -> {
                    if (!value.trim().equalsIgnoreCase("true") && !value.trim().equalsIgnoreCase("false")) {
                        throw new IllegalArgumentException();
                    }
                }
                default -> { }
            }
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid_value", "Value must be of type " + type);
        }
    }

    private synchronized void reload() {
        Map<String, String> fresh = new ConcurrentHashMap<>();
        jdbc.query("select key, value from policy_settings", rs -> {
            fresh.put(rs.getString(1), rs.getString(2));
        });
        cache.clear();
        cache.putAll(fresh);
        loadedAt = System.currentTimeMillis();
    }
}
