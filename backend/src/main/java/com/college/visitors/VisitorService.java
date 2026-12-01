package com.college.visitors;

import com.college.hostel.HostelService;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Visitors and gate passes. Hosts pre-register visitors (or the gate registers walk-ins); visits to hostel residents
 * need the warden's approval and are allowed only in visiting hours. Students request gate passes; the HOD (or the
 * warden for hostel residents) approves; the gate records exit and return, and late returns are flagged.
 */
@Service
@Transactional
public class VisitorService {

    public record VisitorInput(@NotBlank @Size(max = 200) String name, @Size(max = 32) String phone, @NotBlank @Size(max = 500) String purpose,
                               UUID hostUserId, Instant expectedAt) {
    }

    public record CheckInInput(@Size(max = 20) String badgeNo) {
    }

    public record Visitor(UUID id, String passNo, String name, String phone, String purpose, UUID hostUserId, String hostName, boolean hostelVisit,
                          Instant expectedAt, String status, String badgeNo, Instant checkedInAt, Instant checkedOutAt) {
    }

    public record GatePassInput(@NotBlank @Size(max = 500) String reason, @NotNull Instant leaveAt, @NotNull Instant returnBy) {
    }

    public record DecisionInput(boolean approve, @Size(max = 500) String note) {
    }

    public record GatePass(UUID id, String passNo, UUID studentId, String studentName, String rollNo, String reason, Instant leaveAt, Instant returnBy,
                           String status, String decidedBy, String decisionNote, Instant exitedAt, Instant returnedAt, boolean late, boolean canDecide) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final HostelService hostel;
    private final PolicyService policy;
    private final SequenceService sequences;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public VisitorService(JdbcTemplate jdbc, CurrentUser currentUser, HostelService hostel, PolicyService policy, SequenceService sequences,
                          AuditService audit, NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.hostel = hostel;
        this.policy = policy;
        this.sequences = sequences;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== visitors

    /** Staff pre-register their own visitors; the gate (visitors.manage) registers walk-ins for any host. */
    public Visitor register(VisitorInput in) {
        AuthContext ctx = currentUser.get();
        boolean gate = ctx.has("visitors.manage");
        UUID host = in.hostUserId() != null ? in.hostUserId() : ctx.userId();
        if (!gate && !host.equals(ctx.userId())) throw ApiException.forbidden("You can register visitors only for yourself");
        boolean isStaff = !jdbc.queryForList("select id from staff where user_id = ?", UUID.class, ctx.userId()).isEmpty();
        boolean hostelVisit = hostel.isResident(host);
        if (!gate && !isStaff && !hostelVisit) throw ApiException.forbidden("Visitors are registered by staff or at the gate");
        String status = hostelVisit ? "PENDING_APPROVAL" : "EXPECTED";
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into visitors (id, pass_no, name, phone, purpose, host_user_id, hostel_visit, expected_at, status, created_by, created_at)
                values (?,?,?,?,?,?,?,?,?,?, now())
                """, id, number("VIS"), in.name().trim(), blank(in.phone()), in.purpose().trim(), host, hostelVisit,
                in.expectedAt() == null ? null : Timestamp.from(in.expectedAt()), status, ctx.userId());
        if (hostelVisit) {
            jdbc.queryForList("""
                    select distinct b.warden_user_id from hostel_allocations a join students s on s.id = a.student_id join hostel_rooms r on r.id = a.room_id
                    join hostel_blocks b on b.id = r.block_id where s.user_id = ? and a.status = 'ACTIVE' and b.warden_user_id is not null
                    """, UUID.class, host).forEach(w -> notifications.notify(w, "visitor", "Hostel visit to approve: " + in.name(), in.purpose(), "/visitors"));
        } else if (!host.equals(ctx.userId())) {
            notifications.notify(host, "visitor", "Visitor at the gate: " + in.name(), in.purpose(), "/visitors");
        }
        audit.record("visitor.register", "Visitor", id, in.name());
        return visitor(id);
    }

    /** Warden decision on a hostel visit. */
    public Visitor decideHostelVisit(UUID id, DecisionInput in) {
        AuthContext ctx = currentUser.require("hostel.manage");
        if (jdbc.update("update visitors set status = ?, decided_by = ? where id = ? and status = 'PENDING_APPROVAL'",
                in.approve() ? "EXPECTED" : "DENIED", ctx.userId(), id) == 0) throw ApiException.conflict("not_pending", "This visit is not waiting for approval");
        audit.record("visitor.hostel_decision", "Visitor", id, in.approve() ? "APPROVED" : "DENIED");
        return visitor(id);
    }

    public Visitor checkIn(UUID id, CheckInInput in) {
        AuthContext ctx = currentUser.require("visitors.manage");
        Visitor v = visitor(id);
        if ("PENDING_APPROVAL".equals(v.status())) throw ApiException.rule("needs_approval", "The warden has not approved this hostel visit");
        if (!"EXPECTED".equals(v.status())) throw ApiException.conflict("invalid_state", "The visitor is " + v.status().toLowerCase().replace('_', ' '));
        if (v.hostelVisit()) {
            LocalTime now = LocalTime.now(props.zone());
            LocalTime from = LocalTime.parse(policy.get("hostel.visiting_from", "16:00"));
            LocalTime to = LocalTime.parse(policy.get("hostel.visiting_to", "19:00"));
            if (now.isBefore(from) || now.isAfter(to)) throw ApiException.rule("outside_visiting_hours", "Hostel visiting hours are " + from + "–" + to);
        }
        jdbc.update("update visitors set status = 'CHECKED_IN', checked_in_at = now(), badge_no = ? where id = ?", blank(in.badgeNo()), id);
        if (v.hostUserId() != null) notifications.notify(v.hostUserId(), "visitor", v.name() + " has arrived", null, "/visitors");
        audit.record("visitor.check_in", "Visitor", id, ctx.displayName());
        return visitor(id);
    }

    public Visitor checkOut(UUID id) {
        currentUser.require("visitors.manage");
        if (jdbc.update("update visitors set status = 'CHECKED_OUT', checked_out_at = now() where id = ? and status = 'CHECKED_IN'", id) == 0) {
            throw ApiException.conflict("not_inside", "The visitor is not checked in");
        }
        audit.record("visitor.check_out", "Visitor", id, null);
        return visitor(id);
    }

    public Visitor cancel(UUID id) {
        AuthContext ctx = currentUser.get();
        Visitor v = visitor(id);
        UUID creator = jdbc.queryForObject("select created_by from visitors where id = ?", UUID.class, id);
        if (!ctx.isUser(creator) && !ctx.isUser(v.hostUserId()) && !ctx.has("visitors.manage")) throw ApiException.notFound("Visitor");
        if (jdbc.update("update visitors set status = 'CANCELLED' where id = ? and status in ('PENDING_APPROVAL','EXPECTED')", id) == 0) {
            throw ApiException.conflict("not_open", "The visit can no longer be cancelled");
        }
        return visitor(id);
    }

    /** The gate sees today's and upcoming visitors; hosts see their own; wardens see hostel visits. */
    @Transactional(readOnly = true)
    public List<Visitor> list(String scope) {
        AuthContext ctx = currentUser.get();
        String sql = visitorSql() + " where ";
        return switch (scope == null ? "mine" : scope) {
            case "gate" -> {
                currentUser.require("visitors.manage");
                yield jdbc.query(sql + "(v.status in ('EXPECTED','CHECKED_IN','PENDING_APPROVAL') or v.created_at > now() - interval '1 day')"
                        + " order by coalesce(v.expected_at, v.created_at) desc limit 300", (rs, i) -> visitor(rs));
            }
            case "hostel" -> {
                currentUser.require("hostel.manage");
                yield jdbc.query(sql + "v.hostel_visit and v.created_at > now() - interval '30 days' order by v.created_at desc limit 300", (rs, i) -> visitor(rs));
            }
            default -> jdbc.query(sql + "(v.host_user_id = ? or v.created_by = ?) order by coalesce(v.expected_at, v.created_at) desc limit 300",
                    (rs, i) -> visitor(rs), ctx.userId(), ctx.userId());
        };
    }

    // ================================================================== gate passes

    public GatePass requestPass(GatePassInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> s = jdbc.queryForList("select id, full_name from students where user_id = ? and status = 'ACTIVE'", ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("Only students request gate passes"));
        if (!in.returnBy().isAfter(in.leaveAt())) throw ApiException.badRequest("invalid_times", "Return must be after leaving");
        if (in.leaveAt().isBefore(Instant.now().minus(Duration.ofMinutes(15)))) throw ApiException.rule("in_past", "The leaving time has passed");
        int max = policy.getInt("gatepass.max_hours", 12);
        if (Duration.between(in.leaveAt(), in.returnBy()).toHours() > max) throw ApiException.rule("too_long", "A gate pass is for at most " + max + " hours; apply for leave instead");
        UUID id = UUID.randomUUID();
        jdbc.update("insert into gate_passes (id, pass_no, student_id, reason, leave_at, return_by, created_at) values (?,?,?,?,?,?, now())",
                id, number("GP"), s.get("id"), in.reason().trim(), Timestamp.from(in.leaveAt()), Timestamp.from(in.returnBy()));
        approvers((UUID) s.get("id")).forEach(u -> notifications.notify(u, "gatepass", "Gate pass to approve: " + s.get("full_name"), in.reason(), "/gate-passes"));
        audit.record("gatepass.request", "GatePass", id, in.reason());
        return pass(ctx, id);
    }

    public GatePass decide(UUID id, DecisionInput in) {
        AuthContext ctx = currentUser.get();
        GatePass p = pass(ctx, id);
        if (!p.canDecide()) throw ApiException.forbidden("You cannot decide this gate pass");
        if (jdbc.update("update gate_passes set status = ?, decided_by = ?, decision_note = ? where id = ? and status = 'PENDING'",
                in.approve() ? "APPROVED" : "REJECTED", ctx.userId(), blank(in.note()), id) == 0) throw ApiException.conflict("decided", "Already decided");
        jdbc.queryForList("select s.user_id from gate_passes g join students s on s.id = g.student_id where g.id = ?", UUID.class, id).forEach(u ->
                notifications.notify(u, "gatepass", "Gate pass " + (in.approve() ? "approved" : "rejected"), in.note(), "/gate-passes"));
        audit.record("gatepass.decide", "GatePass", id, in.approve() ? "APPROVED" : "REJECTED");
        return pass(ctx, id);
    }

    /** At the gate: the student leaves (approved pass, from 30 minutes before the planned time until return-by). */
    public GatePass exit(UUID id) {
        AuthContext ctx = currentUser.require("visitors.manage");
        GatePass p = pass(ctx, id);
        if (!"APPROVED".equals(p.status())) throw ApiException.rule("not_approved", "The gate pass is " + p.status().toLowerCase());
        Instant now = Instant.now();
        if (now.isBefore(p.leaveAt().minus(Duration.ofMinutes(30))) || now.isAfter(p.returnBy())) throw ApiException.rule("outside_window", "The pass is not valid at this time");
        jdbc.update("update gate_passes set status = 'OUT', exited_at = now() where id = ? and status = 'APPROVED'", id);
        audit.record("gatepass.exit", "GatePass", id, null);
        return pass(ctx, id);
    }

    public GatePass returned(UUID id) {
        AuthContext ctx = currentUser.require("visitors.manage");
        GatePass p = pass(ctx, id);
        if (!"OUT".equals(p.status())) throw ApiException.conflict("not_out", "The student has not left on this pass");
        boolean late = Instant.now().isAfter(p.returnBy());
        jdbc.update("update gate_passes set status = 'RETURNED', returned_at = now(), late = ? where id = ?", late, id);
        if (late) approvers(p.studentId()).forEach(u -> notifications.notify(u, "gatepass", "Late return: " + p.studentName(), null, "/gate-passes"));
        audit.record("gatepass.return", "GatePass", id, late ? "late" : "on time");
        return pass(ctx, id);
    }

    @Transactional(readOnly = true)
    public List<GatePass> passes(String scope) {
        AuthContext ctx = currentUser.get();
        List<UUID> ids = switch (scope == null ? "mine" : scope) {
            case "approve" -> jdbc.queryForList("select id from gate_passes where status = 'PENDING' order by leave_at", UUID.class).stream()
                    .filter(id -> pass(ctx, id).canDecide()).toList();
            case "gate" -> {
                currentUser.require("visitors.manage");
                yield jdbc.queryForList("""
                        select id from gate_passes where status in ('APPROVED','OUT') and leave_at < now() + interval '1 day' order by leave_at
                        """, UUID.class);
            }
            default -> jdbc.queryForList("""
                    select g.id from gate_passes g join students s on s.id = g.student_id where s.user_id = ? order by g.created_at desc limit 100
                    """, UUID.class, ctx.userId());
        };
        return ids.stream().map(id -> pass(ctx, id)).toList();
    }

    // ================================================================== helpers

    /** HODs of the student's department, plus their hostel block's warden for residents. */
    private List<UUID> approvers(UUID studentId) {
        return jdbc.queryForList("""
                select distinct ur.user_id from user_roles ur join roles r on r.id = ur.role_id join students s on s.id = ?
                join programs p on p.id = s.program_id
                where r.code = 'HOD' and ur.department_id = p.department_id and ur.revoked_at is null
                union
                select b.warden_user_id from hostel_allocations a join hostel_rooms hr on hr.id = a.room_id join hostel_blocks b on b.id = hr.block_id
                where a.student_id = ? and a.status = 'ACTIVE' and b.warden_user_id is not null
                """, UUID.class, studentId, studentId);
    }

    private boolean canDecide(AuthContext ctx, UUID studentId) {
        if (!ctx.has("gatepass.approve")) return false;
        if (ctx.hasCollegeWide("gatepass.approve") && !ctx.hasRole("HOSTEL_WARDEN")) return true;
        return approvers(studentId).contains(ctx.userId());
    }

    private GatePass pass(AuthContext ctx, UUID id) {
        return jdbc.query("""
                select g.*, s.full_name, s.roll_no, s.user_id student_user, u.display_name decider from gate_passes g join students s on s.id = g.student_id
                left join users u on u.id = g.decided_by where g.id = ?
                """, (rs, i) -> {
            UUID student = rs.getObject("student_id", UUID.class);
            boolean decide = canDecide(ctx, student) && !ctx.isUser(rs.getObject("student_user", UUID.class));
            if (!ctx.isUser(rs.getObject("student_user", UUID.class)) && !decide && !ctx.has("visitors.manage") && !ctx.has("gatepass.approve")) {
                throw ApiException.notFound("Gate pass");
            }
            return new GatePass(id, rs.getString("pass_no"), student, rs.getString("full_name"), rs.getString("roll_no"), rs.getString("reason"),
                    rs.getTimestamp("leave_at").toInstant(), rs.getTimestamp("return_by").toInstant(), rs.getString("status"), rs.getString("decider"),
                    rs.getString("decision_note"), ts(rs, "exited_at"), ts(rs, "returned_at"), rs.getBoolean("late"), decide && "PENDING".equals(rs.getString("status")));
        }, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Gate pass"));
    }

    private Visitor visitor(UUID id) {
        return jdbc.query(visitorSql() + " where v.id = ?", (rs, i) -> visitor(rs), id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Visitor"));
    }

    private static String visitorSql() {
        return "select v.*, u.display_name host_name from visitors v left join users u on u.id = v.host_user_id";
    }

    private static Visitor visitor(ResultSet rs) throws SQLException {
        return new Visitor(rs.getObject("id", UUID.class), rs.getString("pass_no"), rs.getString("name"), rs.getString("phone"), rs.getString("purpose"),
                rs.getObject("host_user_id", UUID.class), rs.getString("host_name"), rs.getBoolean("hostel_visit"), ts(rs, "expected_at"), rs.getString("status"),
                rs.getString("badge_no"), ts(rs, "checked_in_at"), ts(rs, "checked_out_at"));
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private String number(String prefix) {
        int year = LocalDate.now(props.zone()).getYear();
        return sequences.format(prefix + "-" + year, 5, sequences.next(prefix.toLowerCase() + "." + year));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
