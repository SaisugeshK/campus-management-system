package com.college.activities;

import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Clubs, sports and cultural activities: club membership, events with capacity and a waitlist (a cancellation moves
 * the first waitlisted student up), attendance marked by the organiser, and numbered participation certificates
 * with a public verification code once an event is completed.
 */
@Service
@Transactional
public class ActivityService {

    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record ClubInput(@NotBlank @Size(max = 200) String name, @NotBlank @Pattern(regexp = "CLUB|SPORT|CULTURAL|SOCIAL") String kind,
                            @Size(max = 2000) String description, UUID coordinatorUserId, @Min(1) Integer maxMembers, Boolean active) {
    }

    public record Club(UUID id, String name, String kind, String description, UUID coordinatorUserId, String coordinatorName, Integer maxMembers,
                       boolean active, int members, String myRole, boolean canManage) {
    }

    public record Member(UUID studentId, String rollNo, String name, String role, LocalDate joinedOn) {
    }

    public record EventInput(UUID clubId, @NotBlank @Size(max = 300) String title,
                             @NotBlank @Pattern(regexp = "EVENT|COMPETITION|WORKSHOP|MATCH|PERFORMANCE") String kind,
                             @Size(max = 4000) String description, @Size(max = 200) String venue, @NotNull Instant startsAt, @NotNull Instant endsAt,
                             @Min(1) Integer capacity, Instant registrationDeadline) {
    }

    public record Event(UUID id, UUID clubId, String clubName, String title, String kind, String description, String venue, Instant startsAt,
                        Instant endsAt, Integer capacity, Instant registrationDeadline, String status, int registered, int waitlisted,
                        String myStatus, UUID myRegistrationId, String myCertificateNo, boolean canManage, boolean canRegister) {
    }

    public record Registration(UUID id, UUID studentId, String rollNo, String name, String status, Instant registeredAt, String certificateNo) {
    }

    public record AttendanceInput(@NotNull List<UUID> attended) {
    }

    public record CertificateView(String certificateNo, String code, String studentName, String rollNo, String eventTitle, String clubName,
                                  Instant eventDate, String college) {
    }

    public record PublicCertificate(String certificateNo, String studentName, String eventTitle, LocalDate eventDate) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final SequenceService sequences;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public ActivityService(JdbcTemplate jdbc, CurrentUser currentUser, SequenceService sequences, AuditService audit,
                           NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.sequences = sequences;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== clubs

    @Transactional(readOnly = true)
    public List<Club> clubs() {
        AuthContext ctx = currentUser.get();
        return jdbc.queryForList("select id from clubs where active or ? order by name", UUID.class, ctx.has("activities.manage"))
                .stream().map(id -> club(ctx, id)).toList();
    }

    public Club saveClub(UUID id, ClubInput in) {
        AuthContext ctx = currentUser.require("activities.manage");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into clubs (id, name, kind, description, coordinator_user_id, max_members, active, created_at, updated_at) values (?,?,?,?,?,?,?, now(), now())
                        """, id, in.name().trim(), in.kind(), blank(in.description()), in.coordinatorUserId(), in.maxMembers(), in.active() == null || in.active());
            } else if (jdbc.update("""
                    update clubs set name = ?, kind = ?, description = ?, coordinator_user_id = ?, max_members = ?, active = ?, updated_at = now() where id = ?
                    """, in.name().trim(), in.kind(), blank(in.description()), in.coordinatorUserId(), in.maxMembers(), in.active() == null || in.active(), id) == 0) {
                throw ApiException.notFound("Club");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_club", "A club with this name already exists");
        }
        audit.record("activity.club_save", "Club", id, in.name());
        return club(ctx, id);
    }

    public Club join(UUID clubId) {
        AuthContext ctx = currentUser.require("activities.participate");
        UUID student = myStudent(ctx);
        Map<String, Object> c = jdbc.queryForList("select * from clubs where id = ? and active for update", clubId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Club"));
        Integer members = jdbc.queryForObject("select count(*) from club_members where club_id = ? and status = 'ACTIVE'", Integer.class, clubId);
        if (c.get("max_members") != null && members != null && members >= (Integer) c.get("max_members")) throw ApiException.rule("club_full", "The club is full");
        try {
            jdbc.update("insert into club_members (id, club_id, student_id, joined_on) values (?,?,?,?)", UUID.randomUUID(), clubId, student, today());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_member", "You are already a member");
        }
        audit.record("activity.join", "Club", clubId, null);
        return club(ctx, clubId);
    }

    public Club leave(UUID clubId) {
        AuthContext ctx = currentUser.get();
        UUID student = myStudent(ctx);
        if (jdbc.update("update club_members set status = 'LEFT', left_on = ? where club_id = ? and student_id = ? and status = 'ACTIVE'",
                today(), clubId, student) == 0) throw ApiException.notFound("Membership");
        audit.record("activity.leave", "Club", clubId, null);
        return club(ctx, clubId);
    }

    @Transactional(readOnly = true)
    public List<Member> members(UUID clubId) {
        AuthContext ctx = currentUser.get();
        if (!canManageClub(ctx, clubId)) throw ApiException.forbidden("Only the club coordinator sees the member list");
        return jdbc.query("""
                select s.id, s.roll_no, s.full_name, m.role, m.joined_on from club_members m join students s on s.id = m.student_id
                where m.club_id = ? and m.status = 'ACTIVE' order by s.full_name
                """, (rs, i) -> new Member(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, LocalDate.class)), clubId);
    }

    // ================================================================== events

    @Transactional(readOnly = true)
    public List<Event> events(boolean includePast) {
        AuthContext ctx = currentUser.get();
        return jdbc.queryForList("select id from activity_events where (? or ends_at > now() - interval '1 day') order by starts_at limit 200",
                UUID.class, includePast).stream().map(id -> event(ctx, id)).toList();
    }

    @Transactional(readOnly = true)
    public Event eventDetail(UUID id) {
        return event(currentUser.get(), id);
    }

    public Event saveEvent(UUID id, EventInput in) {
        AuthContext ctx = currentUser.get();
        if (in.clubId() != null ? !canManageClub(ctx, in.clubId()) : !ctx.has("activities.manage")) throw ApiException.forbidden("You cannot organise events for this club");
        if (!in.endsAt().isAfter(in.startsAt())) throw ApiException.badRequest("invalid_times", "The end must be after the start");
        if (in.registrationDeadline() != null && in.registrationDeadline().isAfter(in.startsAt())) throw ApiException.badRequest("invalid_deadline", "Registration must close before the event starts");
        if (id == null) {
            id = UUID.randomUUID();
            jdbc.update("""
                    insert into activity_events (id, club_id, title, kind, description, venue, starts_at, ends_at, capacity, registration_deadline, created_by, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, in.clubId(), in.title().trim(), in.kind(), blank(in.description()), blank(in.venue()), Timestamp.from(in.startsAt()),
                    Timestamp.from(in.endsAt()), in.capacity(), in.registrationDeadline() == null ? null : Timestamp.from(in.registrationDeadline()), ctx.userId());
        } else {
            Map<String, Object> e = lockEvent(id);
            if (!"OPEN".equals(e.get("status")) && !"CLOSED".equals(e.get("status"))) throw ApiException.rule("not_editable", "Completed or cancelled events cannot be edited");
            Integer registered = jdbc.queryForObject("select count(*) from activity_registrations where event_id = ? and status = 'REGISTERED'", Integer.class, id);
            if (in.capacity() != null && registered != null && registered > in.capacity()) throw ApiException.rule("below_registrations", registered + " students are already registered");
            jdbc.update("""
                    update activity_events set club_id = ?, title = ?, kind = ?, description = ?, venue = ?, starts_at = ?, ends_at = ?, capacity = ?,
                      registration_deadline = ?, updated_at = now(), version = version + 1 where id = ?
                    """, in.clubId(), in.title().trim(), in.kind(), blank(in.description()), blank(in.venue()), Timestamp.from(in.startsAt()),
                    Timestamp.from(in.endsAt()), in.capacity(), in.registrationDeadline() == null ? null : Timestamp.from(in.registrationDeadline()), id);
            promoteWaitlist(id);
        }
        audit.record("activity.event_save", "ActivityEvent", id, in.title());
        return event(ctx, id);
    }

    /** Registers the student; when the event is full they join the waitlist. */
    public Event register(UUID eventId) {
        AuthContext ctx = currentUser.require("activities.participate");
        UUID student = myStudent(ctx);
        Map<String, Object> e = lockEvent(eventId);
        if (!"OPEN".equals(e.get("status"))) throw ApiException.rule("not_open", "Registration is closed");
        Instant deadline = e.get("registration_deadline") == null ? ((Timestamp) e.get("starts_at")).toInstant() : ((Timestamp) e.get("registration_deadline")).toInstant();
        if (Instant.now().isAfter(deadline)) throw ApiException.rule("deadline_passed", "Registration has closed");
        Integer registered = jdbc.queryForObject("select count(*) from activity_registrations where event_id = ? and status = 'REGISTERED'", Integer.class, eventId);
        boolean full = e.get("capacity") != null && registered != null && registered >= (Integer) e.get("capacity");
        try {
            jdbc.update("""
                    insert into activity_registrations (id, event_id, student_id, status, registered_at, updated_at) values (?,?,?,?, now(), now())
                    """, UUID.randomUUID(), eventId, student, full ? "WAITLISTED" : "REGISTERED");
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("already_registered", "You are already registered");
        }
        audit.record("activity.register", "ActivityEvent", eventId, full ? "WAITLISTED" : "REGISTERED");
        return event(ctx, eventId);
    }

    public Event cancelRegistration(UUID eventId) {
        AuthContext ctx = currentUser.get();
        UUID student = myStudent(ctx);
        Map<String, Object> e = lockEvent(eventId);
        if (!"OPEN".equals(e.get("status")) && !"CLOSED".equals(e.get("status"))) throw ApiException.rule("not_open", "The event is over");
        if (jdbc.update("""
                update activity_registrations set status = 'CANCELLED', updated_at = now() where event_id = ? and student_id = ? and status in ('REGISTERED','WAITLISTED')
                """, eventId, student) == 0) throw ApiException.notFound("Registration");
        promoteWaitlist(eventId);
        audit.record("activity.cancel_registration", "ActivityEvent", eventId, null);
        return event(ctx, eventId);
    }

    private void promoteWaitlist(UUID eventId) {
        Map<String, Object> e = jdbc.queryForMap("select title, capacity from activity_events where id = ?", eventId);
        while (true) {
            Integer registered = jdbc.queryForObject("select count(*) from activity_registrations where event_id = ? and status = 'REGISTERED'", Integer.class, eventId);
            if (e.get("capacity") != null && registered != null && registered >= (Integer) e.get("capacity")) return;
            UUID next = jdbc.queryForList("""
                    select id from activity_registrations where event_id = ? and status = 'WAITLISTED' order by registered_at limit 1
                    """, UUID.class, eventId).stream().findFirst().orElse(null);
            if (next == null) return;
            jdbc.update("update activity_registrations set status = 'REGISTERED', updated_at = now() where id = ?", next);
            jdbc.queryForList("""
                    select s.user_id from activity_registrations r join students s on s.id = r.student_id where r.id = ? and s.user_id is not null
                    """, UUID.class, next).forEach(u -> notifications.notify(u, "activity", "You have a place: " + e.get("title"), "Moved up from the waitlist", "/activities"));
        }
    }

    @Transactional(readOnly = true)
    public List<Registration> registrations(UUID eventId) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> e = lockFree(eventId);
        if (!canManageEvent(ctx, e)) throw ApiException.forbidden("Only the organiser sees registrations");
        return jdbc.query("""
                select r.id, s.id, s.roll_no, s.full_name, r.status, r.registered_at, r.certificate_no from activity_registrations r
                join students s on s.id = r.student_id where r.event_id = ? and r.status <> 'CANCELLED' order by r.status, r.registered_at
                """, (rs, i) -> new Registration(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getTimestamp(6).toInstant(), rs.getString(7)), eventId);
    }

    public Event setStatus(UUID eventId, String status) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> e = lockEvent(eventId);
        if (!canManageEvent(ctx, e)) throw ApiException.forbidden("Only the organiser can change the event");
        String from = (String) e.get("status");
        boolean ok = switch (status) {
            case "CLOSED" -> "OPEN".equals(from);
            case "OPEN" -> "CLOSED".equals(from);
            case "CANCELLED" -> List.of("OPEN", "CLOSED").contains(from);
            default -> false;
        };
        if (!ok) throw ApiException.rule("invalid_transition", "A " + from.toLowerCase() + " event cannot become " + status.toLowerCase());
        jdbc.update("update activity_events set status = ?, updated_at = now(), version = version + 1 where id = ?", status, eventId);
        if ("CANCELLED".equals(status)) {
            jdbc.queryForList("""
                    select s.user_id from activity_registrations r join students s on s.id = r.student_id
                    where r.event_id = ? and r.status in ('REGISTERED','WAITLISTED') and s.user_id is not null
                    """, UUID.class, eventId).forEach(u -> notifications.notify(u, "activity", "Cancelled: " + e.get("title"), null, "/activities"));
        }
        audit.record("activity.event_status", "ActivityEvent", eventId, status);
        return event(ctx, eventId);
    }

    /**
     * Records attendance after the event and completes it: listed registered students are ATTENDED and get a numbered
     * participation certificate; the other registered students are ABSENT. Runs once.
     */
    public Event complete(UUID eventId, AttendanceInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> e = lockEvent(eventId);
        if (!canManageEvent(ctx, e)) throw ApiException.forbidden("Only the organiser can record attendance");
        if (!List.of("OPEN", "CLOSED").contains((String) e.get("status"))) throw ApiException.conflict("not_open", "The event is already " + ((String) e.get("status")).toLowerCase());
        if (((Timestamp) e.get("starts_at")).toInstant().isAfter(Instant.now())) throw ApiException.rule("not_started", "Record attendance after the event has started");
        List<UUID> registered = jdbc.queryForList("select student_id from activity_registrations where event_id = ? and status = 'REGISTERED'", UUID.class, eventId);
        for (UUID s : in.attended()) if (!registered.contains(s)) throw ApiException.badRequest("not_registered", "A listed student is not registered for this event");
        int year = today().getYear();
        for (UUID s : registered) {
            boolean present = in.attended().contains(s);
            String no = present ? sequences.format("ACT-" + year, 5, sequences.next("activity_certificate." + year)) : null;
            jdbc.update("""
                    update activity_registrations set status = ?, certificate_no = ?, certificate_code = ?, updated_at = now()
                    where event_id = ? and student_id = ? and status = 'REGISTERED'
                    """, present ? "ATTENDED" : "ABSENT", no, present ? code() : null, eventId, s);
            if (present) {
                jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, s).forEach(u ->
                        notifications.notify(u, "activity", "Participation certificate: " + e.get("title"), no, "/activities/" + eventId));
            }
        }
        jdbc.update("update activity_registrations set status = 'CANCELLED', updated_at = now() where event_id = ? and status = 'WAITLISTED'", eventId);
        jdbc.update("update activity_events set status = 'COMPLETED', updated_at = now(), version = version + 1 where id = ?", eventId);
        audit.record("activity.complete", "ActivityEvent", eventId, in.attended().size() + " attended of " + registered.size());
        return event(ctx, eventId);
    }

    @Transactional(readOnly = true)
    public CertificateView certificate(UUID eventId) {
        AuthContext ctx = currentUser.get();
        return jdbc.query("""
                select r.certificate_no, r.certificate_code, s.full_name, s.roll_no, e.title, c.name, e.starts_at, (select name from colleges limit 1)
                from activity_registrations r join students s on s.id = r.student_id join activity_events e on e.id = r.event_id
                left join clubs c on c.id = e.club_id where r.event_id = ? and s.user_id = ? and r.status = 'ATTENDED'
                """, (rs, i) -> new CertificateView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getString(8)), eventId, ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Certificate"));
    }

    /** Public, minimal data: confirms a participation certificate. */
    @Transactional(readOnly = true)
    public PublicCertificate verify(String code) {
        if (code == null || !code.matches("[A-Z0-9]{6,20}")) throw ApiException.notFound("Certificate");
        return jdbc.query("""
                select r.certificate_no, s.full_name, e.title, e.starts_at from activity_registrations r join students s on s.id = r.student_id
                join activity_events e on e.id = r.event_id where r.certificate_code = ?
                """, (rs, i) -> new PublicCertificate(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getTimestamp(4).toInstant().atZone(props.zone()).toLocalDate()), code).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Certificate"));
    }

    // ================================================================== helpers

    private boolean canManageClub(AuthContext ctx, UUID clubId) {
        if (ctx.has("activities.manage")) return true;
        Integer n = jdbc.queryForObject("select count(*) from clubs where id = ? and coordinator_user_id = ?", Integer.class, clubId, ctx.userId());
        return n != null && n > 0;
    }

    private boolean canManageEvent(AuthContext ctx, Map<String, Object> e) {
        return ctx.isUser((UUID) e.get("created_by")) || ctx.has("activities.manage") || (e.get("club_id") != null && canManageClub(ctx, (UUID) e.get("club_id")));
    }

    private UUID myStudent(AuthContext ctx) {
        return jdbc.queryForList("select id from students where user_id = ? and status = 'ACTIVE'", UUID.class, ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("Only students can join activities"));
    }

    private Map<String, Object> lockEvent(UUID id) {
        return jdbc.queryForList("select * from activity_events where id = ? for update", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Event"));
    }

    private Map<String, Object> lockFree(UUID id) {
        return jdbc.queryForList("select * from activity_events where id = ?", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Event"));
    }

    private Club club(AuthContext ctx, UUID id) {
        return jdbc.query("""
                select c.*, u.display_name coord, (select count(*) from club_members m where m.club_id = c.id and m.status = 'ACTIVE') members,
                  (select m.role from club_members m join students s on s.id = m.student_id where m.club_id = c.id and m.status = 'ACTIVE' and s.user_id = ?) my_role
                from clubs c left join users u on u.id = c.coordinator_user_id where c.id = ?
                """, (rs, i) -> new Club(id, rs.getString("name"), rs.getString("kind"), rs.getString("description"),
                rs.getObject("coordinator_user_id", UUID.class), rs.getString("coord"), (Integer) rs.getObject("max_members"), rs.getBoolean("active"),
                rs.getInt("members"), rs.getString("my_role"), canManageClub(ctx, id)), ctx.userId(), id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Club"));
    }

    private Event event(AuthContext ctx, UUID id) {
        Map<String, Object> e = lockFree(id);
        Map<String, Object> counts = jdbc.queryForMap("""
                select count(*) filter (where status in ('REGISTERED','ATTENDED','ABSENT')) reg, count(*) filter (where status = 'WAITLISTED') wait
                from activity_registrations where event_id = ?
                """, id);
        Map<String, Object> mine = jdbc.queryForList("""
                select r.id, r.status, r.certificate_no from activity_registrations r join students s on s.id = r.student_id
                where r.event_id = ? and s.user_id = ? and r.status <> 'CANCELLED'
                """, id, ctx.userId()).stream().findFirst().orElse(Map.of());
        String club = e.get("club_id") == null ? null : jdbc.queryForObject("select name from clubs where id = ?", String.class, e.get("club_id"));
        Instant deadline = e.get("registration_deadline") == null ? ((Timestamp) e.get("starts_at")).toInstant() : ((Timestamp) e.get("registration_deadline")).toInstant();
        boolean student = !jdbc.queryForList("select id from students where user_id = ? and status = 'ACTIVE'", UUID.class, ctx.userId()).isEmpty();
        return new Event(id, (UUID) e.get("club_id"), club, (String) e.get("title"), (String) e.get("kind"), (String) e.get("description"),
                (String) e.get("venue"), ((Timestamp) e.get("starts_at")).toInstant(), ((Timestamp) e.get("ends_at")).toInstant(), (Integer) e.get("capacity"),
                e.get("registration_deadline") == null ? null : ((Timestamp) e.get("registration_deadline")).toInstant(), (String) e.get("status"),
                ((Number) counts.get("reg")).intValue(), ((Number) counts.get("wait")).intValue(), (String) mine.get("status"), (UUID) mine.get("id"),
                (String) mine.get("certificate_no"), canManageEvent(ctx, e),
                student && mine.isEmpty() && "OPEN".equals(e.get("status")) && Instant.now().isBefore(deadline) && ctx.has("activities.participate"));
    }

    private LocalDate today() {
        return LocalDate.now(props.zone());
    }

    private static String code() {
        StringBuilder b = new StringBuilder(10);
        for (int i = 0; i < 10; i++) b.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        return b.toString();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
