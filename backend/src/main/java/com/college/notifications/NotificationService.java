package com.college.notifications;

import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * In-app notifications and queued outbound messages. Everything is written in the caller's transaction:
 * if the business change rolls back, no notification or email is sent (transactional outbox).
 */
@Service
public class NotificationService {

    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final JsonMapper json;

    public NotificationService(JdbcTemplate jdbc, EntityManager em, JsonMapper json) {
        this.jdbc = jdbc;
        this.em = em;
        this.json = json;
    }

    /** In-app notification. A non-null dedupe key suppresses repeats for the same user. */
    @Transactional(propagation = Propagation.REQUIRED)
    public void notify(UUID userId, String category, String title, String body, String link, String dedupeKey) {
        jdbc.update("""
                insert into notifications (id, user_id, category, title, body, link, dedupe_key, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (user_id, dedupe_key) where dedupe_key is not null do nothing
                """, UUID.randomUUID(), userId, category, truncate(title, 200), truncate(body, 2000), link, dedupeKey,
                Timestamp.from(Instant.now()));
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void notify(UUID userId, String category, String title, String body, String link) {
        notify(userId, category, title, body, link, null);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void notifyAll(Collection<UUID> userIds, String category, String title, String body, String link) {
        for (UUID id : userIds) notify(id, category, title, body, link, null);
    }

    /** Notifies everyone currently holding a role (optionally limited to one department). */
    @Transactional(propagation = Propagation.REQUIRED)
    public List<UUID> notifyRole(String roleCode, UUID departmentId, String category, String title, String body, String link) {
        List<UUID> ids = usersWithRole(roleCode, departmentId);
        notifyAll(ids, category, title, body, link);
        return ids;
    }

    public List<UUID> usersWithRole(String roleCode, UUID departmentId) {
        LocalDate today = LocalDate.now();
        return jdbc.queryForList("""
                select distinct ur.user_id from user_roles ur
                join roles r on r.id = ur.role_id
                join users u on u.id = ur.user_id and u.status = 'ACTIVE'
                where r.code = ? and ur.revoked_at is null
                  and ur.valid_from <= ? and (ur.valid_to is null or ur.valid_to >= ?)
                  and (cast(? as uuid) is null or ur.department_id is null or ur.department_id = ?)
                """, UUID.class, roleCode, today, today, departmentId, departmentId);
    }

    /** Queues an email through the outbox; delivered by {@link OutboxWorker} outside this transaction. */
    @Transactional(propagation = Propagation.REQUIRED)
    public void email(String to, String subject, String body) {
        OutboxEvent e = new OutboxEvent();
        e.setEventType(OutboxEvent.EMAIL);
        e.setChannelKey(to);
        e.setPayload(json.writeValueAsString(Map.of("to", to, "subject", subject, "body", body)));
        e.setNextAttemptAt(Instant.now());
        e.setCreatedAt(Instant.now());
        em.persist(e);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void emailUser(UUID userId, String subject, String body) {
        List<String> emails = jdbc.queryForList("select email from users where id = ?", String.class, userId);
        if (!emails.isEmpty()) email(emails.get(0), subject, body);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
