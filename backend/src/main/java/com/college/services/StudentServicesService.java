package com.college.services;

import com.college.finance.FinanceStatus;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Student services (PLAN.md section 5): support tickets, grievances, lost and found, disciplinary records and leaving
 * clearance. Grievances and discipline are sensitive and need their own permissions; the submitter of an anonymous
 * grievance is never shown to handlers. Clearance is computed from the live records of each office (library loans,
 * fees, hostel, transport), so it cannot be signed off while something is outstanding.
 */
@Service
@Transactional
public class StudentServicesService {

    public record TicketInput(@NotBlank @Pattern(regexp = "IT|FACILITIES|ACADEMIC|FEES|HOSTEL|TRANSPORT|OTHER") String category,
                              @Pattern(regexp = "LOW|NORMAL|HIGH") String priority, @NotBlank @Size(max = 300) String subject,
                              @NotBlank @Size(max = 4000) String description) {
    }

    public record TicketUpdate(@Pattern(regexp = "OPEN|IN_PROGRESS|RESOLVED|CLOSED") String status, UUID assignedTo, @Size(max = 4000) String comment,
                               boolean internal) {
    }

    public record Comment(String author, String body, boolean internal, Instant at) {
    }

    public record Ticket(UUID id, String ticketNo, String raisedBy, String category, String priority, String subject, String description, String status,
                         String assignedTo, Instant createdAt, Instant resolvedAt, List<Comment> comments, boolean canManage) {
    }

    public record GrievanceInput(@NotBlank @Pattern(regexp = "ACADEMIC|HARASSMENT|DISCRIMINATION|FACILITIES|ADMINISTRATION|OTHER") String category,
                                 @NotBlank @Size(max = 300) String subject, @NotBlank @Size(max = 8000) String description, boolean anonymous) {
    }

    public record GrievanceDecision(@NotBlank @Pattern(regexp = "UNDER_REVIEW|RESOLVED|REJECTED") String status, @Size(max = 4000) String resolution) {
    }

    public record Grievance(UUID id, String grievanceNo, String raisedBy, boolean anonymous, String category, String subject, String description,
                            String status, String resolution, Instant createdAt, Instant resolvedAt) {
    }

    public record LostFoundInput(@NotBlank @Pattern(regexp = "LOST|FOUND") String kind, @NotBlank @Size(max = 1000) String description,
                                 @Size(max = 200) String location, @NotNull LocalDate eventDate) {
    }

    public record LostFoundUpdate(@NotBlank @Pattern(regexp = "RETURNED|CLOSED") String status, @Size(max = 200) String returnedTo) {
    }

    public record LostFound(UUID id, String kind, String description, String location, LocalDate eventDate, String reportedBy, String status,
                            String returnedTo, Instant createdAt, boolean mine) {
    }

    public record DisciplineInput(@NotNull UUID studentId, @NotNull LocalDate incidentDate, @NotBlank @Size(max = 4000) String description,
                                  @NotBlank @Pattern(regexp = "WARNING|FINE|SUSPENSION|OTHER") String action, @Size(max = 1000) String actionDetail) {
    }

    public record Discipline(UUID id, UUID studentId, String studentName, String rollNo, LocalDate incidentDate, String description, String action,
                             String actionDetail, String status, String recordedBy, Instant createdAt) {
    }

    public record ClearanceInput(@NotBlank @Pattern(regexp = "GRADUATION|TRANSFER|WITHDRAWAL") String reason) {
    }

    public record ClearanceItem(String office, boolean cleared, String detail) {
    }

    public record Clearance(UUID id, UUID studentId, String studentName, String reason, String status, Instant createdAt, Instant clearedAt,
                            List<ClearanceItem> items, boolean allClear) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final SequenceService sequences;
    private final FinanceStatus finance;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public StudentServicesService(JdbcTemplate jdbc, CurrentUser currentUser, SequenceService sequences, FinanceStatus finance, AuditService audit,
                                  NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.sequences = sequences;
        this.finance = finance;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== tickets

    public Ticket raiseTicket(TicketInput in) {
        AuthContext ctx = currentUser.get();
        UUID id = UUID.randomUUID();
        String no = number("TKT");
        jdbc.update("""
                insert into support_tickets (id, ticket_no, raised_by, category, priority, subject, description, created_at, updated_at)
                values (?,?,?,?,?,?,?, now(), now())
                """, id, no, ctx.userId(), in.category(), in.priority() == null ? "NORMAL" : in.priority(), in.subject().trim(), in.description().trim());
        notifications.notifyRole("OFFICE_STAFF", null, "ticket", "New ticket " + no + ": " + in.subject(), null, "/services/tickets/" + id);
        audit.record("ticket.raise", "SupportTicket", id, no);
        return ticket(ctx, id);
    }

    @Transactional(readOnly = true)
    public List<Ticket> tickets(boolean all, String status) {
        AuthContext ctx = currentUser.get();
        boolean manager = all && ctx.has("tickets.manage");
        return jdbc.queryForList("""
                select id from support_tickets where (? or raised_by = ?) and (cast(? as varchar) is null or status = ?) order by created_at desc limit 300
                """, UUID.class, manager, ctx.userId(), status, status).stream().map(id -> ticket(ctx, id)).toList();
    }

    @Transactional(readOnly = true)
    public Ticket ticketDetail(UUID id) {
        return ticket(currentUser.get(), id);
    }

    /** Staff change status / assignee and comment; the person who raised it can add (non-internal) comments. */
    public Ticket updateTicket(UUID id, TicketUpdate in) {
        AuthContext ctx = currentUser.get();
        Ticket t = ticket(ctx, id);
        boolean owner = jdbc.queryForObject("select raised_by from support_tickets where id = ?", UUID.class, id).equals(ctx.userId());
        if (!t.canManage() && (in.status() != null || in.assignedTo() != null || in.internal())) throw ApiException.forbidden("Only support staff can change the ticket");
        if (in.status() != null) {
            jdbc.update("""
                    update support_tickets set status = ?, resolved_at = case when ? in ('RESOLVED','CLOSED') then coalesce(resolved_at, now()) else null end,
                      updated_at = now() where id = ?
                    """, in.status(), in.status(), id);
        }
        if (in.assignedTo() != null) jdbc.update("update support_tickets set assigned_to = ?, updated_at = now() where id = ?", in.assignedTo(), id);
        if (in.comment() != null && !in.comment().isBlank()) {
            if (!owner && !t.canManage()) throw ApiException.notFound("Ticket");
            jdbc.update("insert into ticket_comments (id, ticket_id, author_id, body, internal, created_at) values (?,?,?,?,?, now())",
                    UUID.randomUUID(), id, ctx.userId(), in.comment().trim(), in.internal() && t.canManage());
        }
        if (t.canManage() && !owner && (in.status() != null || (in.comment() != null && !in.internal()))) {
            UUID raiser = jdbc.queryForObject("select raised_by from support_tickets where id = ?", UUID.class, id);
            notifications.notify(raiser, "ticket", t.ticketNo() + " updated" + (in.status() != null ? ": " + in.status().toLowerCase().replace('_', ' ') : ""), null, "/services/tickets/" + id);
        }
        audit.record("ticket.update", "SupportTicket", id, in.status());
        return ticket(ctx, id);
    }

    // ================================================================== grievances

    public Grievance raiseGrievance(GrievanceInput in) {
        AuthContext ctx = currentUser.get();
        UUID id = UUID.randomUUID();
        String no = number("GRV");
        jdbc.update("""
                insert into grievances (id, grievance_no, raised_by, anonymous, category, subject, description, created_at, updated_at) values (?,?,?,?,?,?,?, now(), now())
                """, id, no, ctx.userId(), in.anonymous(), in.category(), in.subject().trim(), in.description().trim());
        for (UUID u : jdbc.queryForList("""
                select distinct ur.user_id from user_roles ur join role_permissions rp on rp.role_id = ur.role_id
                where rp.permission_key = 'grievances.manage' and ur.revoked_at is null
                """, UUID.class)) {
            notifications.notify(u, "grievance", "New grievance " + no, in.category().toLowerCase(), "/services/grievances");
        }
        // The audit entry does not name the submitter of an anonymous grievance.
        audit.record("grievance.raise", "Grievance", id, no + (in.anonymous() ? " (anonymous)" : ""));
        return grievance(ctx, id);
    }

    @Transactional(readOnly = true)
    public List<Grievance> grievances(boolean handlerView) {
        AuthContext ctx = currentUser.get();
        if (handlerView && !ctx.hasCollegeWide("grievances.manage")) throw ApiException.forbidden("Grievances are handled by the grievance committee");
        return jdbc.queryForList("select id from grievances where (? or raised_by = ?) order by created_at desc limit 300", UUID.class, handlerView, ctx.userId())
                .stream().map(id -> grievance(ctx, id)).toList();
    }

    public Grievance decideGrievance(UUID id, GrievanceDecision in) {
        AuthContext ctx = currentUser.get();
        if (!ctx.hasCollegeWide("grievances.manage")) throw ApiException.forbidden("Grievances are handled by the grievance committee");
        UUID raiser = jdbc.queryForList("select raised_by from grievances where id = ? for update", UUID.class, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Grievance"));
        if (raiser.equals(ctx.userId())) throw ApiException.forbidden("You cannot handle your own grievance");
        if (!"UNDER_REVIEW".equals(in.status()) && (in.resolution() == null || in.resolution().isBlank())) {
            throw ApiException.badRequest("resolution_required", "Explain the outcome to the person who raised it");
        }
        if (jdbc.update("""
                update grievances set status = ?, resolution = coalesce(?, resolution), handled_by = ?, updated_at = now(),
                  resolved_at = case when ? in ('RESOLVED','REJECTED') then now() else null end where id = ? and status in ('SUBMITTED','UNDER_REVIEW')
                """, in.status(), blank(in.resolution()), ctx.userId(), in.status(), id) == 0) throw ApiException.conflict("closed", "The grievance is already closed");
        notifications.notify(raiser, "grievance", "Your grievance is " + in.status().toLowerCase().replace('_', ' '), null, "/services/grievances");
        audit.record("grievance.decide", "Grievance", id, in.status());
        return grievance(ctx, id);
    }

    // ================================================================== lost and found

    public LostFound reportLostFound(LostFoundInput in) {
        AuthContext ctx = currentUser.get();
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into lost_found_items (id, kind, description, location, event_date, reported_by, created_at, updated_at) values (?,?,?,?,?,?, now(), now())
                """, id, in.kind(), in.description().trim(), blank(in.location()), in.eventDate(), ctx.userId());
        audit.record("lostfound.report", "LostFoundItem", id, in.kind());
        return lostFound(ctx).stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
    }

    /** Open items are visible to everyone (descriptions only); reporters' names only to staff handling them. */
    @Transactional(readOnly = true)
    public List<LostFound> lostFound(AuthContext ctx) {
        boolean staff = ctx.has("tickets.manage");
        return jdbc.query("""
                select l.*, u.display_name reporter from lost_found_items l join users u on u.id = l.reported_by
                where l.status = 'OPEN' or l.reported_by = ? or ? order by l.created_at desc limit 300
                """, (rs, i) -> new LostFound(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("description"), rs.getString("location"),
                rs.getObject("event_date", LocalDate.class), staff ? rs.getString("reporter") : null, rs.getString("status"),
                staff ? rs.getString("returned_to") : null, rs.getTimestamp("created_at").toInstant(), ctx.isUser(rs.getObject("reported_by", UUID.class))),
                ctx.userId(), staff);
    }

    @Transactional(readOnly = true)
    public List<LostFound> lostFound() {
        return lostFound(currentUser.get());
    }

    public LostFound updateLostFound(UUID id, LostFoundUpdate in) {
        AuthContext ctx = currentUser.require("tickets.manage");
        if ("RETURNED".equals(in.status()) && (in.returnedTo() == null || in.returnedTo().isBlank())) throw ApiException.badRequest("returned_to_required", "Record who collected it");
        if (jdbc.update("update lost_found_items set status = ?, returned_to = ?, handled_by = ?, updated_at = now() where id = ? and status = 'OPEN'",
                in.status(), blank(in.returnedTo()), ctx.userId(), id) == 0) throw ApiException.conflict("closed", "The item is already closed");
        audit.record("lostfound.update", "LostFoundItem", id, in.status());
        return lostFound(ctx).stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
    }

    // ================================================================== discipline

    public Discipline recordDiscipline(DisciplineInput in) {
        AuthContext ctx = currentUser.require("discipline.manage");
        Map<String, Object> s = jdbc.queryForList("select user_id from students where id = ?", in.studentId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Student"));
        if (in.incidentDate().isAfter(LocalDate.now(props.zone()))) throw ApiException.badRequest("future_date", "The incident date is in the future");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into disciplinary_records (id, student_id, incident_date, description, action, action_detail, recorded_by, created_at, updated_at)
                values (?,?,?,?,?,?,?, now(), now())
                """, id, in.studentId(), in.incidentDate(), in.description().trim(), in.action(), blank(in.actionDetail()), ctx.userId());
        if (s.get("user_id") != null) notifications.notify((UUID) s.get("user_id"), "discipline", "A disciplinary record was added to your file", null, "/services/discipline/me");
        audit.record("discipline.record", "Student", in.studentId(), in.action());
        return disciplineRows("d.id = ?", id).get(0);
    }

    public List<Discipline> discipline(UUID studentId) {
        currentUser.require("discipline.manage");
        audit.record("discipline.view", "Student", studentId, "Disciplinary records viewed");
        return studentId == null ? disciplineRows("true") : disciplineRows("d.student_id = ?", studentId);
    }

    /** Students see their own records (due process). */
    @Transactional(readOnly = true)
    public List<Discipline> myDiscipline() {
        AuthContext ctx = currentUser.get();
        return disciplineRows("s.user_id = ?", ctx.userId());
    }

    public Discipline closeDiscipline(UUID id) {
        currentUser.require("discipline.manage");
        if (jdbc.update("update disciplinary_records set status = 'CLOSED', updated_at = now() where id = ? and status = 'OPEN'", id) == 0) {
            throw ApiException.conflict("closed", "The record is already closed");
        }
        audit.record("discipline.close", "DisciplinaryRecord", id, null);
        return disciplineRows("d.id = ?", id).get(0);
    }

    // ================================================================== clearance

    public Clearance requestClearance(ClearanceInput in) {
        AuthContext ctx = currentUser.get();
        UUID student = jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("Only students request clearance"));
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("insert into student_clearances (id, student_id, reason, created_at) values (?,?,?, now())", id, student, in.reason());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("already_requested", "You already have a clearance in progress");
        }
        audit.record("clearance.request", "Student", student, in.reason());
        return clearance(id);
    }

    @Transactional(readOnly = true)
    public List<Clearance> clearances(boolean mine) {
        AuthContext ctx = currentUser.get();
        if (!mine && !ctx.has("tickets.manage") && !ctx.has("students.manage")) throw ApiException.forbidden("Clearance is handled by the office");
        return jdbc.queryForList("""
                select c.id from student_clearances c join students s on s.id = c.student_id where (not ? or s.user_id = ?) order by c.created_at desc limit 300
                """, UUID.class, mine, ctx.userId()).stream().map(this::clearance).toList();
    }

    /** The office completes clearance only when every office is clear. */
    public Clearance completeClearance(UUID id) {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("tickets.manage") && !ctx.has("students.manage")) throw ApiException.forbidden("Clearance is handled by the office");
        jdbc.query("select id from student_clearances where id = ? for update", rs -> {
        }, id);
        Clearance c = clearance(id);
        if (!"IN_PROGRESS".equals(c.status())) throw ApiException.conflict("closed", "The clearance is already " + c.status().toLowerCase());
        if (!c.allClear()) {
            throw ApiException.rule("not_clear", "Outstanding: " + String.join("; ", c.items().stream().filter(x -> !x.cleared()).map(x -> x.office() + " — " + x.detail()).toList()));
        }
        jdbc.update("update student_clearances set status = 'CLEARED', cleared_at = now() where id = ?", id);
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, c.studentId()).forEach(u ->
                notifications.notify(u, "clearance", "Your clearance is complete", null, "/services/clearance"));
        audit.record("clearance.complete", "Student", c.studentId(), c.reason());
        return clearance(id);
    }

    private Clearance clearance(UUID id) {
        Map<String, Object> c = jdbc.queryForList("""
                select c.*, s.full_name, s.user_id from student_clearances c join students s on s.id = c.student_id where c.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Clearance"));
        UUID student = (UUID) c.get("student_id");
        UUID user = (UUID) c.get("user_id");
        List<ClearanceItem> items = new ArrayList<>();
        Integer loans = user == null ? 0 : jdbc.queryForObject("select count(*) from library_loans where borrower_id = ? and returned_at is null", Integer.class, user);
        items.add(new ClearanceItem("Library", loans == null || loans == 0, loans == null || loans == 0 ? "No books on loan" : loans + " book(s) not returned"));
        BigDecimal due = finance.outstanding(student);
        items.add(new ClearanceItem("Fees", due == null || due.signum() == 0, due == null || due.signum() == 0 ? "No dues" : "Outstanding " + due));
        Integer hostel = jdbc.queryForObject("select count(*) from hostel_allocations where student_id = ? and status = 'ACTIVE'", Integer.class, student);
        items.add(new ClearanceItem("Hostel", hostel == null || hostel == 0, hostel == null || hostel == 0 ? "Not a resident" : "Still allocated a room"));
        Integer bus = user == null ? 0 : jdbc.queryForObject("select count(*) from transport_allocations where user_id = ? and status = 'ACTIVE'", Integer.class, user);
        items.add(new ClearanceItem("Transport", bus == null || bus == 0, bus == null || bus == 0 ? "No bus allocation" : "Bus allocation still active"));
        boolean clear = items.stream().allMatch(ClearanceItem::cleared);
        return new Clearance(id, student, (String) c.get("full_name"), (String) c.get("reason"), (String) c.get("status"),
                ((java.sql.Timestamp) c.get("created_at")).toInstant(), c.get("cleared_at") == null ? null : ((java.sql.Timestamp) c.get("cleared_at")).toInstant(), items, clear);
    }

    // ================================================================== helpers

    private Ticket ticket(AuthContext ctx, UUID id) {
        boolean manager = ctx.has("tickets.manage");
        Ticket t = jdbc.query("""
                select t.*, u.display_name raiser, a.display_name assignee from support_tickets t join users u on u.id = t.raised_by
                left join users a on a.id = t.assigned_to where t.id = ?
                """, (rs, i) -> new Ticket(id, rs.getString("ticket_no"), rs.getString("raiser"), rs.getString("category"), rs.getString("priority"),
                rs.getString("subject"), rs.getString("description"), rs.getString("status"), rs.getString("assignee"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant(), List.of(), manager), id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Ticket"));
        UUID raiser = jdbc.queryForObject("select raised_by from support_tickets where id = ?", UUID.class, id);
        if (!manager && !ctx.isUser(raiser)) throw ApiException.notFound("Ticket");
        List<Comment> comments = jdbc.query("""
                select c.body, c.internal, c.created_at, u.display_name from ticket_comments c join users u on u.id = c.author_id
                where c.ticket_id = ? and (? or not c.internal) order by c.created_at
                """, (rs, i) -> new Comment(rs.getString(4), rs.getString(1), rs.getBoolean(2), rs.getTimestamp(3).toInstant()), id, manager);
        return new Ticket(t.id(), t.ticketNo(), t.raisedBy(), t.category(), t.priority(), t.subject(), t.description(), t.status(), t.assignedTo(),
                t.createdAt(), t.resolvedAt(), comments, manager);
    }

    private Grievance grievance(AuthContext ctx, UUID id) {
        return jdbc.query("""
                select g.*, u.display_name raiser from grievances g join users u on u.id = g.raised_by where g.id = ?
                """, (rs, i) -> {
            boolean mine = ctx.isUser(rs.getObject("raised_by", UUID.class));
            boolean handler = ctx.hasCollegeWide("grievances.manage");
            if (!mine && !handler) throw ApiException.notFound("Grievance");
            boolean anon = rs.getBoolean("anonymous");
            return new Grievance(id, rs.getString("grievance_no"), mine ? "You" : anon ? "Anonymous" : rs.getString("raiser"), anon,
                    rs.getString("category"), rs.getString("subject"), rs.getString("description"), rs.getString("status"), rs.getString("resolution"),
                    rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant());
        }, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Grievance"));
    }

    private List<Discipline> disciplineRows(String where, Object... args) {
        return jdbc.query("""
                select d.*, s.full_name, s.roll_no, u.display_name recorder from disciplinary_records d join students s on s.id = d.student_id
                join users u on u.id = d.recorded_by where\s""" + where + " order by d.incident_date desc", (rs, i) -> discipline(rs), args);
    }

    private static Discipline discipline(ResultSet rs) throws SQLException {
        return new Discipline(rs.getObject("id", UUID.class), rs.getObject("student_id", UUID.class), rs.getString("full_name"), rs.getString("roll_no"),
                rs.getObject("incident_date", LocalDate.class), rs.getString("description"), rs.getString("action"), rs.getString("action_detail"),
                rs.getString("status"), rs.getString("recorder"), rs.getTimestamp("created_at").toInstant());
    }

    private String number(String prefix) {
        int year = LocalDate.now(props.zone()).getYear();
        return sequences.format(prefix + "-" + year, 5, sequences.next(prefix.toLowerCase() + "." + year));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
