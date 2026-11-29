package com.college.students;

import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Faculty adviser (mentor) allocation. One active adviser per student (unique partial index); replacing an adviser
 * closes the previous assignment so history is kept. Advisers decide the ADVISER stage of student permission requests.
 */
@Service
@Transactional
public class AdviserService {

    public record AdviserView(UUID assignmentId, UUID staffId, String staffName, UUID userId, LocalDate fromDate,
                              LocalDate toDate, boolean active) {
    }

    public record AdviseeView(UUID studentId, String rollNo, String fullName, String section, LocalDate fromDate) {
    }

    private final JdbcTemplate jdbc;
    private final StudentService students;
    private final StudentAccess access;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public AdviserService(JdbcTemplate jdbc, StudentService students, StudentAccess access, CurrentUser currentUser,
                          AuditService audit, NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.students = students;
        this.access = access;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public List<AdviserView> history(UUID studentId) {
        AuthContext ctx = currentUser.get();
        Student s = students.get(studentId);
        if (access.level(ctx, s) == StudentAccess.Level.NONE) throw ApiException.notFound("Student");
        return jdbc.query("""
                select a.id, a.staff_id, st.full_name, st.user_id, a.from_date, a.to_date, a.active
                from adviser_assignments a join staff st on st.id = a.staff_id where a.student_id = ? order by a.from_date desc, a.created_at desc
                """, (rs, i) -> new AdviserView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4),
                rs.getDate(5).toLocalDate(), rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate(), rs.getBoolean(7)), studentId);
    }

    public List<AdviserView> assign(UUID studentId, UUID staffId) {
        AuthContext ctx = currentUser.get();
        Student s = students.get(studentId);
        UUID dept = access.departmentOf(s);
        if (!ctx.hasInDepartment("students.manage", dept) && !ctx.hasRoleInDepartment("HOD", dept)) {
            throw ApiException.forbidden("Only the student's HOD or student administration can assign advisers");
        }
        List<Map<String, Object>> staff = jdbc.queryForList(
                "select full_name, user_id from staff where id = ? and staff_type = 'TEACHING' and status = 'ACTIVE'", staffId);
        if (staff.isEmpty()) throw ApiException.badRequest("invalid_adviser", "Advisers must be active teaching staff");
        // Lock the student's assignments so two concurrent re-assignments cannot both close and insert.
        jdbc.query("select id from students where id = ? for update", rs -> {
        }, studentId);
        List<UUID> current = jdbc.queryForList("select staff_id from adviser_assignments where student_id = ? and active", UUID.class, studentId);
        if (current.contains(staffId)) throw ApiException.conflict("already_adviser", "This faculty member is already the adviser");
        LocalDate today = LocalDate.now(props.zone());
        jdbc.update("update adviser_assignments set active = false, to_date = ? where student_id = ? and active", today, studentId);
        jdbc.update("""
                insert into adviser_assignments (id, student_id, staff_id, from_date, active, assigned_by, created_at)
                values (?,?,?,?, true, ?, now())
                """, UUID.randomUUID(), studentId, staffId, today, ctx.userId());
        audit.record("student.adviser_assign", "Student", studentId, "Adviser: " + staff.get(0).get("full_name"));
        UUID adviserUser = (UUID) staff.get(0).get("user_id");
        if (adviserUser != null) {
            notifications.notify(adviserUser, "mentoring", "New advisee: " + s.getFullName(), s.getRollNo(), "/students/" + studentId);
        }
        if (s.getUserId() != null) {
            notifications.notify(s.getUserId(), "mentoring", "Your adviser is " + staff.get(0).get("full_name"), null, "/profile");
        }
        return history(studentId);
    }

    @Transactional(readOnly = true)
    public List<AdviseeView> myAdvisees() {
        UUID me = currentUser.id();
        return jdbc.query("""
                select s.id, s.roll_no, s.full_name, p.code || ' ' || b.name || ' · ' || coalesce(sec.name, '-'), a.from_date
                from adviser_assignments a join staff st on st.id = a.staff_id join students s on s.id = a.student_id
                join batches b on b.id = s.batch_id join programs p on p.id = b.program_id left join sections sec on sec.id = s.section_id
                where st.user_id = ? and a.active order by s.roll_no
                """, (rs, i) -> new AdviseeView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getDate(5).toLocalDate()), me);
    }
}
