package com.college.events;

import com.college.approvals.domain.ApprovalRequest;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Event, guest lecture, industrial visit, conference and external exam permissions (PLAN.md 6.2). People raise these
 * from the generic request form; this module checks the details when they are submitted and, once a request is
 * approved, puts it on the campus calendar exactly once. Organizers then add students to approved trips and events,
 * capped at the approved number, and each student confirms or declines.
 */
@Service
@Transactional
public class EventService {

    static final Set<String> TYPES = Set.of("EVENT", "GUEST_LECTURE", "INDUSTRIAL_VISIT", "CONFERENCE", "EXTERNAL_EXAM");
    /** Types that take students along. */
    static final Set<String> WITH_PARTICIPANTS = Set.of("EVENT", "INDUSTRIAL_VISIT");

    public record EventView(UUID id, UUID requestId, String kind, String title, UUID departmentId, String departmentName,
                            UUID organizerId, String organizerName, LocalDate startDate, LocalDate endDate, String venue,
                            Integer capacity, String status, String cancelReason, int participants, int confirmed,
                            String myConsent, boolean canManage) {
    }

    public record Participant(UUID id, UUID studentId, String studentName, String rollNo, String section,
                              String consentStatus, Instant consentAt) {
    }

    public record EventDetail(EventView event, List<Participant> participants) {
    }

    public record AddParticipantsInput(List<UUID> studentIds, UUID sectionId) {
    }

    public record ConsentInput(@NotNull Boolean confirm) {
    }

    public record CancelInput(@NotBlank @Size(max = 500) String reason) {
    }

    record Details(LocalDate start, LocalDate end, String venue, Integer capacity) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JsonMapper json;
    private final AppProperties props;

    public EventService(JdbcTemplate jdbc, CurrentUser currentUser, AuditService audit, NotificationService notifications,
                        JsonMapper json, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.json = json;
        this.props = props;
    }

    // ================================================================== approval hooks

    /** Checks the request details on (re)submission: dates in order, not in the past, sensible numbers. */
    void validate(ApprovalRequest r) {
        Details d = details(r);
        if (d.start() != null && d.end() != null && d.end().isBefore(d.start())) {
            throw ApiException.badRequest("invalid_dates", "The end date is before the start date");
        }
        if (d.start() != null && d.start().isBefore(LocalDate.now(props.zone()))) {
            throw ApiException.rule("date_in_past", "The date has already passed");
        }
        if (d.capacity() != null && d.capacity() < 1) throw ApiException.badRequest("invalid_participants", "The number of participants must be at least 1");
    }

    /** Puts the approved request on the calendar. Requests without a date (older API clients) get no calendar entry. */
    void onApproved(ApprovalRequest r) {
        Details d = details(r);
        if (d.start() == null) return;
        UUID id = UUID.randomUUID();
        int n = jdbc.update("""
                insert into campus_events (id, request_id, kind, title, department_id, organizer_id, start_date, end_date, venue, capacity,
                  created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?, now(), now()) on conflict (request_id) do nothing
                """, id, r.getId(), r.getRequestType(), r.getTitle(), r.getDepartmentId(), r.getRequesterId(), d.start(),
                d.end() == null ? d.start() : d.end(), d.venue(), WITH_PARTICIPANTS.contains(r.getRequestType()) ? d.capacity() : null);
        if (n > 0) audit.recordAs(r.getRequesterId(), "event.schedule", "CampusEvent", id, r.getTitle());
    }

    /** A revoked approval cancels the calendar entry and tells the students on it. */
    void onRevoked(ApprovalRequest r) {
        jdbc.queryForList("select id from campus_events where request_id = ? and status = 'SCHEDULED'", UUID.class, r.getId())
                .forEach(id -> cancelInternal(id, "Approval revoked"));
    }

    // ================================================================== calendar

    @Transactional(readOnly = true)
    public List<EventView> calendar(LocalDate from, LocalDate to) {
        AuthContext ctx = currentUser.get();
        LocalDate f = from == null ? LocalDate.now(props.zone()).minusDays(7) : from;
        LocalDate t = to == null ? f.plusDays(120) : to;
        if (t.isBefore(f) || t.isAfter(f.plusDays(400))) throw ApiException.badRequest("invalid_range", "Choose a range of at most 400 days");
        return jdbc.query("select * from campus_events where end_date >= ? and start_date <= ? order by start_date, title",
                (rs, i) -> view(ctx, rs), f, t);
    }

    /** Approved trips and events the current student is on. */
    @Transactional(readOnly = true)
    public List<EventView> myTrips() {
        AuthContext ctx = currentUser.get();
        return jdbc.query("""
                select e.* from campus_events e join event_participants p on p.event_id = e.id join students s on s.id = p.student_id
                where s.user_id = ? order by e.start_date desc
                """, (rs, i) -> view(ctx, rs), ctx.userId());
    }

    @Transactional(readOnly = true)
    public EventDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        EventView e = load(ctx, id);
        List<Participant> people = e.canManage() ? participants(id) : List.of();
        return new EventDetail(e, people);
    }

    // ================================================================== participants

    /** Adds students (listed, or a whole section) up to the approved number. Concurrent adds are serialized. */
    public EventDetail addParticipants(UUID id, AddParticipantsInput in) {
        AuthContext ctx = currentUser.get();
        jdbc.query("select id from campus_events where id = ? for update", rs -> {
        }, id);
        EventView e = load(ctx, id);
        if (!e.canManage()) throw ApiException.forbidden("Only the organizer can add participants");
        if (!WITH_PARTICIPANTS.contains(e.kind())) throw ApiException.rule("no_participants", "This kind of permission does not take students");
        if (!"SCHEDULED".equals(e.status())) throw ApiException.rule("not_scheduled", "The event is " + e.status().toLowerCase());
        if (e.endDate().isBefore(LocalDate.now(props.zone()))) throw ApiException.rule("event_over", "The event is over");
        Set<UUID> wanted = new LinkedHashSet<>();
        if (in.studentIds() != null) wanted.addAll(in.studentIds());
        if (in.sectionId() != null) {
            wanted.addAll(jdbc.queryForList("select id from students where section_id = ? and status = 'ACTIVE' order by roll_no", UUID.class, in.sectionId()));
        }
        if (wanted.isEmpty()) throw ApiException.badRequest("no_students", "Choose students or a section");
        List<UUID> fresh = new ArrayList<>();
        for (UUID s : wanted) {
            Integer active = jdbc.queryForObject("select count(*) from students where id = ? and status = 'ACTIVE'", Integer.class, s);
            if (active == null || active == 0) throw ApiException.badRequest("unknown_student", "A chosen student is not an active student");
            Integer already = jdbc.queryForObject("select count(*) from event_participants where event_id = ? and student_id = ?", Integer.class, id, s);
            if (already == null || already == 0) fresh.add(s);
        }
        if (e.capacity() != null && e.participants() + fresh.size() > e.capacity()) {
            throw ApiException.rule("capacity_exceeded", "The approval is for " + e.capacity() + " students; "
                    + (e.capacity() - e.participants()) + " place(s) left");
        }
        for (UUID s : fresh) {
            jdbc.update("""
                    insert into event_participants (id, event_id, student_id, added_by, created_at) values (?,?,?,?, now())
                    """, UUID.randomUUID(), id, s, ctx.userId());
            jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, s).forEach(u ->
                    notifications.notify(u, "event", "You are on: " + e.title(), "Please confirm whether you will take part", "/events/" + id));
        }
        audit.record("event.participants_add", "CampusEvent", id, fresh.size() + " student(s)");
        return detail(id);
    }

    public EventDetail removeParticipant(UUID id, UUID participantId) {
        AuthContext ctx = currentUser.get();
        EventView e = load(ctx, id);
        if (!e.canManage()) throw ApiException.forbidden("Only the organizer can remove participants");
        int n = jdbc.update("delete from event_participants where id = ? and event_id = ?", participantId, id);
        if (n == 0) throw ApiException.notFound("Participant");
        audit.record("event.participant_remove", "CampusEvent", id, participantId.toString());
        return detail(id);
    }

    /** The student confirms or declines their own place. */
    public EventView consent(UUID id, ConsentInput in) {
        AuthContext ctx = currentUser.get();
        EventView e = load(ctx, id);
        if (!"SCHEDULED".equals(e.status())) throw ApiException.rule("not_scheduled", "The event is " + e.status().toLowerCase());
        int n = jdbc.update("""
                update event_participants set consent_status = ?, consent_at = now()
                where event_id = ? and student_id = (select id from students where user_id = ?)
                """, in.confirm() ? "CONFIRMED" : "DECLINED", id, ctx.userId());
        if (n == 0) throw ApiException.notFound("Your place on this event");
        audit.record("event.consent", "CampusEvent", id, in.confirm() ? "CONFIRMED" : "DECLINED");
        return load(ctx, id);
    }

    public EventView cancel(UUID id, CancelInput in) {
        AuthContext ctx = currentUser.get();
        EventView e = load(ctx, id);
        if (!e.canManage()) throw ApiException.forbidden("Only the organizer can cancel the event");
        if (!"SCHEDULED".equals(e.status())) throw ApiException.conflict("not_scheduled", "The event is already " + e.status().toLowerCase());
        cancelInternal(id, in.reason().trim());
        return load(ctx, id);
    }

    private void cancelInternal(UUID id, String reason) {
        jdbc.update("update campus_events set status = 'CANCELLED', cancel_reason = ?, updated_at = now(), version = version + 1 where id = ?", reason, id);
        String title = jdbc.queryForObject("select title from campus_events where id = ?", String.class, id);
        List<UUID> students = jdbc.queryForList("""
                select s.user_id from event_participants p join students s on s.id = p.student_id
                where p.event_id = ? and s.user_id is not null and p.consent_status <> 'DECLINED'
                """, UUID.class, id);
        notifications.notifyAll(students, "event", "Cancelled: " + title, reason, "/events/" + id);
        audit.record("event.cancel", "CampusEvent", id, reason);
    }

    // ================================================================== helpers

    private EventView load(AuthContext ctx, UUID id) {
        return jdbc.query("select * from campus_events where id = ?", (rs, i) -> view(ctx, rs), id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Event"));
    }

    private EventView view(AuthContext ctx, ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        UUID organizer = rs.getObject("organizer_id", UUID.class);
        UUID dept = rs.getObject("department_id", UUID.class);
        Integer total = jdbc.queryForObject("select count(*) from event_participants where event_id = ?", Integer.class, id);
        Integer confirmed = jdbc.queryForObject("select count(*) from event_participants where event_id = ? and consent_status = 'CONFIRMED'", Integer.class, id);
        String mine = jdbc.queryForList("""
                select p.consent_status from event_participants p join students s on s.id = p.student_id where p.event_id = ? and s.user_id = ?
                """, String.class, id, ctx.userId()).stream().findFirst().orElse(null);
        boolean manage = organizer.equals(ctx.userId()) || ctx.hasCollegeWide("activities.manage");
        return new EventView(id, rs.getObject("request_id", UUID.class), rs.getString("kind"), rs.getString("title"), dept,
                dept == null ? null : jdbc.queryForList("select name from departments where id = ?", String.class, dept).stream().findFirst().orElse(null),
                organizer, jdbc.queryForList("select display_name from users where id = ?", String.class, organizer).stream().findFirst().orElse(null),
                rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class), rs.getString("venue"),
                (Integer) rs.getObject("capacity"), rs.getString("status"), manage ? rs.getString("cancel_reason") : null,
                total == null ? 0 : total, confirmed == null ? 0 : confirmed, mine, manage);
    }

    private List<Participant> participants(UUID id) {
        return jdbc.query("""
                select p.id, s.id, s.full_name, s.roll_no, sec.name, p.consent_status, p.consent_at from event_participants p
                join students s on s.id = p.student_id left join sections sec on sec.id = s.section_id
                where p.event_id = ? order by s.roll_no
                """, (rs, i) -> {
            Timestamp t = rs.getTimestamp(7);
            return new Participant(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), t == null ? null : t.toInstant());
        }, id);
    }

    /** Reads the type-specific fields the request form captures (see frontend requestForms.ts). */
    Details details(ApprovalRequest r) {
        JsonNode p = Optional.ofNullable(r.getPayload()).filter(s -> !s.isBlank()).map(json::readTree).orElse(null);
        if (p == null || !p.isObject()) return new Details(null, null, null, null);
        LocalDate start = date(p, "startDate");
        if (start == null) start = date(p, "date");
        LocalDate end = date(p, "endDate");
        String venue = text(p, "venue");
        if (venue == null) venue = text(p, "location");
        if (venue == null) venue = text(p, "centre");
        Integer capacity = number(p, "students");
        if (capacity == null) capacity = number(p, "expectedParticipants");
        return new Details(start, end, venue, capacity);
    }

    private static LocalDate date(JsonNode p, String field) {
        String s = text(p, field);
        if (s == null) return null;
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("invalid_date", "'" + field + "' is not a valid date");
        }
    }

    private static String text(JsonNode p, String field) {
        JsonNode n = p.get(field);
        if (n == null || n.isNull()) return null;
        String s = n.asString();
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static Integer number(JsonNode p, String field) {
        JsonNode n = p.get(field);
        if (n == null || n.isNull() || (n.isString() && n.asString().isBlank())) return null;
        try {
            return n.isNumber() ? n.asInt() : Integer.parseInt(n.asString().trim());
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("invalid_number", "'" + field + "' is not a number");
        }
    }
}
