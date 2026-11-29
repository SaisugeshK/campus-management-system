package com.college.students;

import com.college.students.StudentDtos.RosterEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Resolves the class roster effective on a date from enrollment history (PLAN.md 6.5). */
@Service
@Transactional(readOnly = true)
public class RosterService {

    private final JdbcTemplate jdbc;

    public RosterService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<RosterEntry> sectionRoster(UUID sectionId, LocalDate date) {
        return jdbc.query("""
                select distinct s.id, s.roll_no, s.full_name from student_enrollments e
                join students s on s.id = e.student_id
                where e.section_id = ? and e.from_date <= ? and (e.to_date is null or e.to_date >= ?)
                  and e.reason not in ('WITHDRAWAL','GRADUATION','TRANSFER')
                order by s.roll_no
                """, (rs, i) -> new RosterEntry((UUID) rs.getObject(1), rs.getString(2), rs.getString(3)), sectionId, date, date);
    }

    /** Roster of an offering: elective offerings use approved subject registrations, others the section roster. */
    public List<RosterEntry> offeringRoster(UUID offeringId, LocalDate date) {
        Boolean elective = jdbc.queryForObject("select elective from course_offerings where id = ?", Boolean.class, offeringId);
        UUID section = jdbc.queryForObject("select section_id from course_offerings where id = ?", UUID.class, offeringId);
        if (Boolean.TRUE.equals(elective) && registrationsAvailable()) {
            return jdbc.query("""
                    select s.id, s.roll_no, s.full_name from subject_registrations r join students s on s.id = r.student_id
                    where r.offering_id = ? and r.status = 'APPROVED' and r.created_at::date <= ? order by s.roll_no
                    """, (rs, i) -> new RosterEntry((UUID) rs.getObject(1), rs.getString(2), rs.getString(3)), offeringId, date);
        }
        return sectionRoster(section, date);
    }

    private boolean registrationsAvailable() {
        Integer n = jdbc.queryForObject("select count(*) from information_schema.tables where table_name = 'subject_registrations'", Integer.class);
        return n != null && n > 0;
    }
}
