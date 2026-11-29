package com.college.notifications;

import com.college.shared.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Delivers queued outbox events with retry and exponential backoff.
 * Claiming and completion are separate short transactions; providers are called with no transaction open.
 */
@Component
public class OutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);
    private static final int BATCH = 20;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final MailProvider mail;
    private final JsonMapper json;
    private final AppProperties props;

    public OutboxWorker(JdbcTemplate jdbc, TransactionTemplate tx, MailProvider mail, JsonMapper json, AppProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.mail = mail;
        this.json = json;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-ms:5000}", initialDelay = 3000)
    public void poll() {
        try {
            processBatch();
        } catch (Exception e) {
            log.warn("Outbox poll failed: {}", e.getMessage());
        }
    }

    /** Processes one batch; returns the number of events attempted. Public for tests and manual triggers. */
    public int processBatch() {
        List<Map<String, Object>> claimed = tx.execute(status -> {
            Instant now = Instant.now();
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select id, event_type, payload, attempts from outbox_events
                    where status in ('PENDING','PROCESSING') and next_attempt_at <= ?
                      and (locked_until is null or locked_until < ?)
                    order by next_attempt_at
                    limit ? for update skip locked
                    """, Timestamp.from(now), Timestamp.from(now), BATCH);
            for (Map<String, Object> r : rows) {
                jdbc.update("update outbox_events set status = 'PROCESSING', locked_until = ? where id = ?",
                        Timestamp.from(now.plus(Duration.ofMinutes(2))), r.get("id"));
            }
            return rows;
        });
        if (claimed == null) return 0;
        for (Map<String, Object> row : claimed) {
            deliver((UUID) row.get("id"), (String) row.get("event_type"), (String) row.get("payload"),
                    ((Number) row.get("attempts")).intValue());
        }
        return claimed.size();
    }

    private void deliver(UUID id, String type, String payload, int attempts) {
        int attemptNo = attempts + 1;
        String error = null;
        String provider = "none";
        try {
            JsonNode p = json.readTree(payload);
            switch (type) {
                case OutboxEvent.EMAIL -> {
                    provider = mail.name();
                    mail.send(p.get("to").asString(), p.get("subject").asString(), p.get("body").asString());
                }
                case OutboxEvent.SMS -> provider = "sms-simulated"; // simulated; no real SMS provider configured
                default -> throw new IllegalStateException("Unknown outbox event type " + type);
            }
        } catch (Exception e) {
            error = e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "" : e.getMessage());
        }
        final String err = error;
        final String prov = provider;
        tx.executeWithoutResult(status -> {
            Instant now = Instant.now();
            jdbc.update("insert into delivery_attempts (id, outbox_id, attempt_no, success, provider, detail, created_at) values (?,?,?,?,?,?,?)",
                    UUID.randomUUID(), id, attemptNo, err == null, prov, err == null ? null : truncate(err), Timestamp.from(now));
            if (err == null) {
                jdbc.update("update outbox_events set status='SENT', attempts=?, completed_at=?, locked_until=null, last_error=null where id=?",
                        attemptNo, Timestamp.from(now), id);
            } else if (attemptNo >= props.outbox().maxAttempts()) {
                jdbc.update("update outbox_events set status='DEAD', attempts=?, locked_until=null, last_error=? where id=?",
                        attemptNo, truncate(err), id);
            } else {
                long backoffSeconds = (long) Math.min(3600, 15 * Math.pow(2, attemptNo - 1));
                jdbc.update("update outbox_events set status='PENDING', attempts=?, next_attempt_at=?, locked_until=null, last_error=? where id=?",
                        attemptNo, Timestamp.from(now.plusSeconds(backoffSeconds)), truncate(err), id);
            }
        });
    }

    private static String truncate(String s) {
        return s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
