package com.college.academics;

import com.college.shared.security.AuthContext;
import com.college.students.RosterService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Who may act on a class allocation (course offering): its teacher, department staff with the given permission, or
 * enrolled students. Shared by lesson plans, learning materials, exams and registration.
 */
@Component
public class OfferingAccess {

    public record OfferingInfo(UUID id, UUID termId, UUID subjectId, UUID sectionId, UUID staffId, UUID departmentId,
                               boolean elective, java.math.BigDecimal credits) {
    }

    private final JdbcTemplate jdbc;
    private final RosterService rosters;

    public OfferingAccess(JdbcTemplate jdbc, RosterService rosters) {
        this.jdbc = jdbc;
        this.rosters = rosters;
    }

    public Optional<OfferingInfo> find(UUID offeringId) {
        List<OfferingInfo> rows = jdbc.query("""
                select o.id, o.term_id, o.subject_id, o.section_id, o.staff_id, p.department_id, o.elective, sub.credits
                from course_offerings o join sections s on s.id = o.section_id join batches b on b.id = s.batch_id
                join programs p on p.id = b.program_id join subjects sub on sub.id = o.subject_id where o.id = ?
                """, (rs, i) -> new OfferingInfo((UUID) rs.getObject(1), (UUID) rs.getObject(2), (UUID) rs.getObject(3),
                (UUID) rs.getObject(4), (UUID) rs.getObject(5), (UUID) rs.getObject(6), rs.getBoolean(7), rs.getBigDecimal(8)), offeringId);
        return rows.stream().findFirst();
    }

    public Optional<UUID> staffIdOf(UUID userId) {
        return jdbc.queryForList("select id from staff where user_id = ?", UUID.class, userId).stream().findFirst();
    }

    public Optional<UUID> studentIdOf(UUID userId) {
        return jdbc.queryForList("select id from students where user_id = ?", UUID.class, userId).stream().findFirst();
    }

    /** The allocated teacher of the offering. */
    public boolean teaches(AuthContext ctx, OfferingInfo o) {
        return staffIdOf(ctx.userId()).map(id -> id.equals(o.staffId())).orElse(false);
    }

    /** Teacher, or department staff holding the permission (e.g. an HOD with timetable.manage). */
    public boolean canManage(AuthContext ctx, OfferingInfo o, String permission) {
        return teaches(ctx, o) || ctx.hasInDepartment(permission, o.departmentId());
    }

    /** The student is on the offering's roster today (section roster, or approved registration for electives). */
    public boolean enrolled(UUID studentId, OfferingInfo o, LocalDate today) {
        return rosters.offeringRoster(o.id(), today).stream().anyMatch(r -> r.studentId().equals(studentId));
    }
}
