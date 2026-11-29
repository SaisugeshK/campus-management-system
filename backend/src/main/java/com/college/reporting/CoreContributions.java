package com.college.reporting;

import com.college.approvals.ApprovalDtos;
import com.college.approvals.ApprovalService;
import com.college.shared.security.AuthContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;

/** Dashboard and search contributions for identity, approvals and notifications. */
@Component
public class CoreContributions implements DashboardContributor, SearchProvider {

    private final JdbcTemplate jdbc;
    private final ApprovalService approvals;

    public CoreContributions(JdbcTemplate jdbc, ApprovalService approvals) {
        this.jdbc = jdbc;
        this.approvals = approvals;
    }

    @Override
    public int order() {
        return 0;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        if (ctx.has("approvals.decide")) {
            List<ApprovalDtos.InboxItem> inbox = approvals.inbox();
            long overdue = inbox.stream().filter(ApprovalDtos.InboxItem::overdue).count();
            d.alertTile("approvals", "Awaiting my approval", inbox.size(), overdue > 0 ? overdue + " overdue" : null, "/approvals", overdue > 0);
            d.panel("approvals", "Approvals waiting for you", inbox.stream().limit(6).map(i -> new Dashboard.ListItem(
                    i.request().title(), i.request().requesterName() + " · " + i.stage().name(), "/approvals/" + i.request().id(),
                    i.request().submittedAt())).toList(), "/approvals");
        }
        Integer open = jdbc.queryForObject("select count(*) from approval_requests where requester_id = ? and status in ('PENDING','RETURNED','DRAFT')",
                Integer.class, ctx.userId());
        Integer returned = jdbc.queryForObject("select count(*) from approval_requests where requester_id = ? and status = 'RETURNED'",
                Integer.class, ctx.userId());
        d.alertTile("my-requests", "My open requests", open, returned != null && returned > 0 ? returned + " returned for changes" : null,
                "/requests", returned != null && returned > 0);
        Integer unread = jdbc.queryForObject("select count(*) from notifications where user_id = ? and read_at is null", Integer.class, ctx.userId());
        d.tile("notifications", "Unread notifications", unread, null, "/notifications");
        d.panel("recent-requests", "My recent requests", jdbc.query("""
                select id, title, status, request_type, created_at from approval_requests where requester_id = ?
                order by created_at desc limit 5
                """, (rs, i) -> new Dashboard.ListItem(rs.getString("title"),
                rs.getString("request_type").replace('_', ' ').toLowerCase() + " · " + rs.getString("status").toLowerCase(),
                "/requests/" + rs.getObject("id"), toInstant(rs.getTimestamp("created_at"))), ctx.userId()), "/requests");
        if (ctx.has("users.view")) {
            Integer users = jdbc.queryForObject("select count(*) from users where status = 'ACTIVE'", Integer.class);
            Integer invited = jdbc.queryForObject("select count(*) from users where status = 'INVITED'", Integer.class);
            d.tile("users", "Active users", users, invited + " invitations pending", "/admin/users");
        }
    }

    @Override
    public List<Hit> search(AuthContext ctx, String like, String raw, int limit) {
        List<Hit> hits = new java.util.ArrayList<>(jdbc.query("""
                select id, title, request_type, status from approval_requests
                where requester_id = ? and lower(title) like ? escape '!' order by created_at desc limit ?
                """, (rs, i) -> new Hit("My requests", rs.getString("id"), rs.getString("title"),
                rs.getString("request_type") + " · " + rs.getString("status"), "/requests/" + rs.getString("id")),
                ctx.userId(), like, limit));
        if (ctx.has("users.view")) {
            hits.addAll(jdbc.query("""
                    select id, display_name, email, status from users
                    where lower(display_name) like ? escape '!' or lower(email) like ? escape '!'
                    order by display_name limit ?
                    """, (rs, i) -> new Hit("Users", rs.getString("id"), rs.getString("display_name"),
                    rs.getString("email") + " · " + rs.getString("status"), "/admin/users/" + rs.getString("id")), like, like, limit));
        }
        return hits;
    }

    private static java.time.Instant toInstant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
