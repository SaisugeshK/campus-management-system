package com.college.exams;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only view of a student's published, credit-bearing results: CGPA, open backlogs and transcript lines. Only
 * current published results count (unpublished marks never appear). Callers do their own access checks.
 */
@Component
public class AcademicRecord {

    public record Line(String termName, String subjectCode, String subjectName, BigDecimal credits, String grade,
                       BigDecimal gradePoint, boolean passed, String examName, Instant publishedAt) {
    }

    public record Standing(BigDecimal cgpa, BigDecimal earnedCredits, int backlogs) {
    }

    private final JdbcTemplate jdbc;

    public AcademicRecord(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** CGPA over the best passing result per subject, credits earned, and subjects not yet passed. */
    public Standing standing(UUID studentId) {
        BigDecimal weighted = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        for (Map<String, Object> r : jdbc.queryForList("""
                select distinct on (r.subject_id) r.credits, r.grade_point, r.passed from exam_results r join exams e on e.id = r.exam_id
                where r.student_id = ? and r.current and e.counts_for_credits
                order by r.subject_id, r.passed desc, r.grade_point desc
                """, studentId)) {
            if (Boolean.TRUE.equals(r.get("passed"))) {
                BigDecimal c = (BigDecimal) r.get("credits");
                credits = credits.add(c);
                weighted = weighted.add(c.multiply((BigDecimal) r.get("grade_point")));
            }
        }
        Integer backlogs = jdbc.queryForObject("""
                select count(distinct r.subject_id) from exam_results r join exams e on e.id = r.exam_id
                where r.student_id = ? and r.current and e.counts_for_credits and not r.passed
                  and not exists (select 1 from exam_results r2 join exams e2 on e2.id = r2.exam_id
                                  where r2.student_id = r.student_id and r2.subject_id = r.subject_id and r2.current and r2.passed
                                    and e2.counts_for_credits)
                """, Integer.class, studentId);
        BigDecimal cgpa = credits.signum() == 0 ? null : weighted.divide(credits, 2, RoundingMode.HALF_UP);
        return new Standing(cgpa, credits, backlogs == null ? 0 : backlogs);
    }

    /** Transcript lines: the latest current result per subject from credit-bearing exams, by term. */
    public List<Line> transcript(UUID studentId) {
        return new ArrayList<>(jdbc.query("""
                select distinct on (r.subject_id) t.name, s.code, s.name, r.credits, r.grade, r.grade_point, r.passed, e.name, r.published_at, t.start_date
                from exam_results r join exams e on e.id = r.exam_id join subjects s on s.id = r.subject_id
                left join terms t on t.id = e.term_id
                where r.student_id = ? and r.current and e.counts_for_credits
                order by r.subject_id, r.passed desc, r.published_at desc
                """, (rs, i) -> new Line(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5),
                rs.getBigDecimal(6), rs.getBoolean(7), rs.getString(8), rs.getTimestamp(9).toInstant()), studentId))
                .stream().sorted((a, b) -> {
                    int c = String.valueOf(a.termName()).compareTo(String.valueOf(b.termName()));
                    return c != 0 ? c : a.subjectCode().compareTo(b.subjectCode());
                }).toList();
    }
}
