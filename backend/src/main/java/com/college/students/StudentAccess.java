package com.college.students;

import com.college.shared.security.AuthContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Who may see a student (PLAN.md section 4): the student, actively linked guardians, college-wide staff with
 * students.view, the HOD of the student's department, faculty teaching the student's section and the student's
 * adviser. Role alone is never enough.
 */
@Component
public class StudentAccess {

    public enum Level { NONE, SELF, GUARDIAN, TEACHER, DEPARTMENT, COLLEGE }

    private final JdbcTemplate jdbc;

    public StudentAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID departmentOf(Student s) {
        return jdbc.queryForObject("select department_id from programs where id = ?", UUID.class, s.getProgramId());
    }

    public Level level(AuthContext ctx, Student s) {
        if (ctx.isUser(s.getUserId())) return Level.SELF;
        if (ctx.hasCollegeWide("students.view")) return Level.COLLEGE;
        UUID dept = departmentOf(s);
        if (ctx.hasRoleInDepartment("HOD", dept) && ctx.hasInDepartment("students.view", dept)) return Level.DEPARTMENT;
        if (ctx.has("students.view") && (teaches(ctx.userId(), s.getSectionId()) || advises(ctx.userId(), s.getId()))) {
            return Level.TEACHER;
        }
        if (guardianLink(ctx.userId(), s.getId()) != null) return Level.GUARDIAN;
        return Level.NONE;
    }

    public boolean teaches(UUID userId, UUID sectionId) {
        if (sectionId == null) return false;
        Integer n = jdbc.queryForObject("""
                select count(*) from course_offerings o join staff st on st.id = o.staff_id join terms t on t.id = o.term_id
                where st.user_id = ? and o.section_id = ? and t.status in ('ACTIVE','PLANNED')
                """, Integer.class, userId, sectionId);
        return n != null && n > 0;
    }

    /** Active faculty adviser of the student. */
    public boolean advises(UUID userId, UUID studentId) {
        Integer c = jdbc.queryForObject("""
                select count(*) from adviser_assignments a join staff st on st.id = a.staff_id
                where st.user_id = ? and a.student_id = ? and a.active
                """, Integer.class, userId, studentId);
        return c != null && c > 0;
    }

    /** Active guardian link of the user to the student, with consent flags; null when none. */
    public GuardianLink guardianLink(UUID userId, UUID studentId) {
        List<GuardianLink> links = jdbc.query("""
                select l.* from guardian_student_links l join guardians g on g.id = l.guardian_id
                where g.user_id = ? and l.student_id = ? and l.active
                """, (rs, i) -> {
            GuardianLink l = new GuardianLink();
            l.setGuardianId((UUID) rs.getObject("guardian_id"));
            l.setStudentId((UUID) rs.getObject("student_id"));
            l.setRelation(rs.getString("relation"));
            l.setCanViewAttendance(rs.getBoolean("can_view_attendance"));
            l.setCanViewResults(rs.getBoolean("can_view_results"));
            l.setCanViewFees(rs.getBoolean("can_view_fees"));
            return l;
        }, userId, studentId);
        return links.isEmpty() ? null : links.get(0);
    }

    /** Area-specific check used by attendance, results and fees. */
    public boolean canViewArea(AuthContext ctx, Student s, String area) {
        Level level = level(ctx, s);
        if (level == Level.NONE) return false;
        if (level != Level.GUARDIAN) return true;
        GuardianLink l = guardianLink(ctx.userId(), s.getId());
        return switch (area) {
            case "attendance" -> l.isCanViewAttendance();
            case "results" -> l.isCanViewResults();
            case "fees" -> l.isCanViewFees();
            default -> true;
        };
    }
}
