package com.college.notifications;

import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.CurrentUser;
import com.college.shared.web.PageResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class NotificationController {

    public record NotificationView(UUID id, String category, String title, String body, String link,
                                   Instant createdAt, Instant readAt) {
    }

    public record CapturedEmail(UUID id, String to, String subject, String body, Instant createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AppProperties props;

    public NotificationController(JdbcTemplate jdbc, CurrentUser currentUser, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.props = props;
    }

    @GetMapping("/notifications")
    public PageResponse<NotificationView> inbox(@RequestParam(defaultValue = "false") boolean unreadOnly,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        UUID me = currentUser.id();
        int s = Math.min(Math.max(size, 1), 100);
        int p = Math.max(page, 0);
        String filter = unreadOnly ? " and read_at is null" : "";
        Long total = jdbc.queryForObject("select count(*) from notifications where user_id = ?" + filter, Long.class, me);
        List<NotificationView> items = jdbc.query(
                "select * from notifications where user_id = ?" + filter + " order by created_at desc limit ? offset ?",
                (rs, i) -> new NotificationView((UUID) rs.getObject("id"), rs.getString("category"), rs.getString("title"),
                        rs.getString("body"), rs.getString("link"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant()),
                me, s, (long) p * s);
        long t = total == null ? 0 : total;
        return new PageResponse<>(items, p, s, t, (int) Math.ceil((double) t / s));
    }

    @GetMapping("/notifications/unread-count")
    public Map<String, Long> unreadCount() {
        Long n = jdbc.queryForObject("select count(*) from notifications where user_id = ? and read_at is null",
                Long.class, currentUser.id());
        return Map.of("count", n == null ? 0 : n);
    }

    @PostMapping("/notifications/{id}/read")
    @Transactional
    public void markRead(@PathVariable UUID id) {
        int n = jdbc.update("update notifications set read_at = coalesce(read_at, ?) where id = ? and user_id = ?",
                Timestamp.from(Instant.now()), id, currentUser.id());
        if (n == 0) throw ApiException.notFound("Notification");
    }

    @PostMapping("/notifications/read-all")
    @Transactional
    public void markAllRead() {
        jdbc.update("update notifications set read_at = ? where user_id = ? and read_at is null",
                Timestamp.from(Instant.now()), currentUser.id());
    }

    /** Local mail capture viewer: demo/test environments only, super admin only. */
    @GetMapping("/dev/mailbox")
    public List<CapturedEmail> mailbox(@RequestParam(required = false) String to) {
        if (props.isProduction()) throw ApiException.notFound("Mailbox");
        currentUser.require("settings.manage");
        return jdbc.query("""
                select * from captured_emails where (cast(? as varchar) is null or lower(to_address) = lower(?))
                order by created_at desc limit 200
                """, (rs, i) -> new CapturedEmail((UUID) rs.getObject("id"), rs.getString("to_address"),
                rs.getString("subject"), rs.getString("body"), rs.getTimestamp("created_at").toInstant()), to, to);
    }
}
