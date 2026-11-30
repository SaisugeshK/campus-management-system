package com.college.resources;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bookable rooms, labs, halls and equipment (PLAN.md 6.9). Overlaps are refused by a database exclusion constraint
 * (pending bookings hold their slot), rooms are also checked against timetabled classes, and resources that need
 * approval go through the RESOURCE_BOOKING route (resource manager). Cancelling a pending booking withdraws its
 * approval request.
 */
@Service
@Transactional
public class ResourceService {

    static final String REQUEST_TYPE = "RESOURCE_BOOKING";
    static final String SUBJECT = "ResourceBooking";

    public record ResourceInput(@NotBlank @Size(max = 40) String code, @NotBlank @Size(max = 200) String name,
                                @NotBlank @Pattern(regexp = "ROOM|LAB|AUDITORIUM|SEMINAR_HALL|EQUIPMENT|SPORTS") String kind,
                                UUID roomId, UUID departmentId, @Min(1) Integer capacity, boolean requiresApproval,
                                @Min(1) @Max(72) Integer maxHours, @Size(max = 2000) String description, Boolean active) {
    }

    public record Resource(UUID id, String code, String name, String kind, UUID roomId, String roomName, UUID departmentId,
                           String departmentName, Integer capacity, boolean requiresApproval, int maxHours, String description,
                           boolean active) {
    }

    public record BookingInput(@NotNull UUID resourceId, @NotBlank @Size(max = 200) String title, @Size(max = 2000) String purpose,
                               @NotNull Instant startsAt, @NotNull Instant endsAt, @Min(1) Integer attendees) {
    }

    public record Booking(UUID id, UUID resourceId, String resourceName, String title, String purpose, Instant startsAt, Instant endsAt,
                          Integer attendees, String status, UUID requestedBy, String requestedByName, UUID approvalRequestId,
                          String decisionNote, boolean canCancel) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final ApprovalService approvals;
    private final AuditService audit;
    private final NotificationService notifications;

    public ResourceService(JdbcTemplate jdbc, CurrentUser currentUser, @Lazy ApprovalService approvals, AuditService audit,
                           NotificationService notifications) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.approvals = approvals;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ================================================================== resources

    @Transactional(readOnly = true)
    public List<Resource> resources(boolean includeInactive) {
        AuthContext ctx = currentUser.get();
        boolean all = includeInactive && ctx.has("resources.manage");
        return jdbc.query("""
                select r.*, rm.code || ' ' || rm.name room_name, d.name dept_name from bookable_resources r
                left join rooms rm on rm.id = r.room_id left join departments d on d.id = r.department_id
                where (? or r.active) order by r.kind, r.name
                """, (rs, i) -> resource(rs), all);
    }

    public Resource saveResource(UUID id, ResourceInput in) {
        currentUser.require("resources.manage");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into bookable_resources (id, code, name, kind, room_id, department_id, capacity, requires_approval, max_hours,
                          description, active, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?, now(), now())
                        """, id, in.code().trim().toUpperCase(), in.name().trim(), in.kind(), in.roomId(), in.departmentId(), in.capacity(),
                        in.requiresApproval(), in.maxHours() == null ? 8 : in.maxHours(), blank(in.description()), in.active() == null || in.active());
            } else if (jdbc.update("""
                    update bookable_resources set code = ?, name = ?, kind = ?, room_id = ?, department_id = ?, capacity = ?, requires_approval = ?,
                      max_hours = ?, description = ?, active = ?, updated_at = now(), version = version + 1 where id = ?
                    """, in.code().trim().toUpperCase(), in.name().trim(), in.kind(), in.roomId(), in.departmentId(), in.capacity(),
                    in.requiresApproval(), in.maxHours() == null ? 8 : in.maxHours(), blank(in.description()), in.active() == null || in.active(), id) == 0) {
                throw ApiException.notFound("Resource");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_resource", "That code or room is already a bookable resource");
        }
        audit.record("resource.save", "BookableResource", id, in.name());
        UUID found = id;
        return resources(true).stream().filter(r -> r.id().equals(found)).findFirst().orElseThrow();
    }

    // ================================================================== bookings

    /** Bookings of a resource in a range (titles of others' bookings are shown; purposes only to the owner and managers). */
    @Transactional(readOnly = true)
    public List<Booking> schedule(UUID resourceId, Instant from, Instant to) {
        AuthContext ctx = currentUser.get();
        if (to.isBefore(from) || Duration.between(from, to).toDays() > 62) throw ApiException.badRequest("invalid_range", "Choose at most two months");
        return jdbc.query(bookingSql() + " where b.resource_id = ? and b.status in ('PENDING','APPROVED') and b.ends_at > ? and b.starts_at < ? order by b.starts_at",
                (rs, i) -> booking(ctx, rs), resourceId, Timestamp.from(from), Timestamp.from(to));
    }

    @Transactional(readOnly = true)
    public List<Booking> mine() {
        AuthContext ctx = currentUser.get();
        return jdbc.query(bookingSql() + " where b.requested_by = ? order by b.starts_at desc limit 200", (rs, i) -> booking(ctx, rs), ctx.userId());
    }

    @Transactional(readOnly = true)
    public List<Booking> managed(String status) {
        AuthContext ctx = currentUser.require("resources.manage");
        return jdbc.query(bookingSql() + " where (cast(? as varchar) is null or b.status = ?) and b.ends_at > now() - interval '7 days' order by b.starts_at limit 300",
                (rs, i) -> booking(ctx, rs), status, status);
    }

    public Booking book(BookingInput in) {
        AuthContext ctx = currentUser.require("resources.book");
        Resource r = resources(false).stream().filter(x -> x.id().equals(in.resourceId())).findFirst()
                .orElseThrow(() -> ApiException.notFound("Resource"));
        if (!in.endsAt().isAfter(in.startsAt())) throw ApiException.badRequest("invalid_times", "The end must be after the start");
        if (in.startsAt().isBefore(Instant.now().minus(Duration.ofMinutes(5)))) throw ApiException.rule("in_past", "Bookings must start in the future");
        if (Duration.between(in.startsAt(), in.endsAt()).toMinutes() > r.maxHours() * 60L) {
            throw ApiException.rule("too_long", "This resource can be booked for at most " + r.maxHours() + " hours at a time");
        }
        if (in.attendees() != null && r.capacity() != null && in.attendees() > r.capacity()) {
            throw ApiException.rule("over_capacity", r.name() + " holds " + r.capacity() + " people");
        }
        if (r.roomId() != null) {
            Integer classes = jdbc.queryForObject("""
                    select count(*) from teaching_sessions where room_id = ? and status <> 'CANCELLED' and start_at < ? and end_at > ?
                    """, Integer.class, r.roomId(), Timestamp.from(in.endsAt()), Timestamp.from(in.startsAt()));
            if (classes != null && classes > 0) throw ApiException.conflict("class_scheduled", "A class is timetabled in this room at that time");
        }
        UUID id = UUID.randomUUID();
        String status = r.requiresApproval() && !ctx.has("resources.manage") ? "PENDING" : "APPROVED";
        try {
            jdbc.update("""
                    insert into resource_bookings (id, resource_id, title, purpose, starts_at, ends_at, attendees, status, requested_by, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, r.id(), in.title().trim(), blank(in.purpose()), Timestamp.from(in.startsAt()), Timestamp.from(in.endsAt()),
                    in.attendees(), status, ctx.userId());
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("slot_taken", "Someone has already booked or requested " + r.name() + " for part of that time");
        }
        if ("PENDING".equals(status)) {
            ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, "Booking: " + r.name() + " — " + in.title().trim(), r.departmentId(), null,
                    Map.of("description", (in.purpose() == null ? "" : in.purpose().trim()) + " (" + in.startsAt() + " to " + in.endsAt() + ")"), SUBJECT, id);
            jdbc.update("update resource_bookings set approval_request_id = ? where id = ?", ar.getId(), id);
        }
        audit.record("resource.book", SUBJECT, id, r.name() + " " + in.startsAt() + " " + status);
        return get(ctx, id);
    }

    public Booking cancel(UUID id) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> b = jdbc.queryForList("select * from resource_bookings where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Booking"));
        if (!ctx.isUser((UUID) b.get("requested_by")) && !ctx.has("resources.manage")) throw ApiException.forbidden("Only the requester or a resource manager can cancel");
        if (!List.of("PENDING", "APPROVED").contains((String) b.get("status"))) throw ApiException.conflict("not_active", "The booking is already " + ((String) b.get("status")).toLowerCase());
        if ("PENDING".equals(b.get("status")) && b.get("approval_request_id") != null) approvals.cancelForSubject((UUID) b.get("approval_request_id"), "Booking cancelled");
        jdbc.update("update resource_bookings set status = 'CANCELLED', updated_at = now(), version = version + 1 where id = ?", id);
        audit.record("resource.cancel", SUBJECT, id, null);
        return get(ctx, id);
    }

    void onDecision(UUID id, String outcome, String note) {
        String status = switch (outcome) {
            case "APPROVED" -> "APPROVED";
            case "REJECTED", "RETURNED" -> "REJECTED";
            case "CANCELLED", "REVOKED" -> "CANCELLED";
            default -> null;
        };
        if (status == null) return;
        int n = jdbc.update("""
                update resource_bookings set status = ?, decision_note = ?, updated_at = now(), version = version + 1 where id = ? and status in ('PENDING','APPROVED')
                """, status, note, id);
        if (n == 0) return;
        jdbc.queryForList("select requested_by from resource_bookings where id = ?", UUID.class, id).forEach(u ->
                notifications.notify(u, "resource", "Booking " + status.toLowerCase(), note, "/resources/bookings"));
    }

    // ================================================================== helpers

    private Booking get(AuthContext ctx, UUID id) {
        return jdbc.query(bookingSql() + " where b.id = ?", (rs, i) -> booking(ctx, rs), id).get(0);
    }

    private static String bookingSql() {
        return """
                select b.*, r.name resource_name, u.display_name requester from resource_bookings b
                join bookable_resources r on r.id = b.resource_id join users u on u.id = b.requested_by
                """;
    }

    private static Booking booking(AuthContext ctx, ResultSet rs) throws SQLException {
        UUID owner = rs.getObject("requested_by", UUID.class);
        boolean mine = ctx.isUser(owner) || ctx.has("resources.manage");
        String status = rs.getString("status");
        return new Booking(rs.getObject("id", UUID.class), rs.getObject("resource_id", UUID.class), rs.getString("resource_name"),
                rs.getString("title"), mine ? rs.getString("purpose") : null, rs.getTimestamp("starts_at").toInstant(),
                rs.getTimestamp("ends_at").toInstant(), (Integer) rs.getObject("attendees"), status, owner, rs.getString("requester"),
                mine ? rs.getObject("approval_request_id", UUID.class) : null, mine ? rs.getString("decision_note") : null,
                mine && List.of("PENDING", "APPROVED").contains(status) && rs.getTimestamp("ends_at").toInstant().isAfter(Instant.now()));
    }

    private static Resource resource(ResultSet rs) throws SQLException {
        return new Resource(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getString("kind"),
                rs.getObject("room_id", UUID.class), rs.getString("room_name"), rs.getObject("department_id", UUID.class), rs.getString("dept_name"),
                (Integer) rs.getObject("capacity"), rs.getBoolean("requires_approval"), rs.getInt("max_hours"), rs.getString("description"),
                rs.getBoolean("active"));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** RESOURCE_BOOKING route outcome → booking status. */
    @Component
    public static class BookingApproval implements ApprovalEffectHandler {
        private final ResourceService service;
        private final JdbcTemplate jdbc;

        public BookingApproval(@Lazy ResourceService service, JdbcTemplate jdbc) {
            this.service = service;
            this.jdbc = jdbc;
        }

        @Override
        public String requestType() {
            return REQUEST_TYPE;
        }

        @Override
        public void onApproved(ApprovalRequest r) {
            apply(r, "APPROVED");
        }

        @Override
        public void onRejected(ApprovalRequest r) {
            apply(r, "REJECTED");
        }

        @Override
        public void onReturned(ApprovalRequest r) {
            apply(r, "RETURNED");
        }

        @Override
        public void onCancelled(ApprovalRequest r) {
            apply(r, "CANCELLED");
        }

        @Override
        public void onRevoked(ApprovalRequest r) {
            apply(r, "REVOKED");
        }

        private void apply(ApprovalRequest r, String outcome) {
            if (!SUBJECT.equals(r.getSubjectType()) || r.getSubjectId() == null) return;
            String note = jdbc.queryForList("""
                    select comment from request_decisions where request_id = ? and comment is not null order by created_at desc limit 1
                    """, String.class, r.getId()).stream().findFirst().orElse(null);
            service.onDecision(r.getSubjectId(), outcome, note);
        }
    }
}
