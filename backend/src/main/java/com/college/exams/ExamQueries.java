package com.college.exams;

import com.college.exams.ExamDtos.*;
import com.college.shared.error.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read model for exams and papers, plus grading by a versioned grade rule. */
@Component
public class ExamQueries {

    private final JdbcTemplate jdbc;

    public ExamQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String EXAM_SELECT = """
            select e.id, e.term_id, t.name, e.name, e.exam_type, e.status, e.min_attendance, e.counts_for_credits,
              (select count(*) from exam_papers p where p.exam_id = e.id),
              (select count(*) from exam_papers p where p.exam_id = e.id and p.status in ('MODERATED','PUBLISHED')),
              e.published_at, e.version
            from exams e join terms t on t.id = e.term_id
            """;

    public List<ExamSummary> exams(UUID termId) {
        return jdbc.query(EXAM_SELECT + " where (cast(? as uuid) is null or e.term_id = ?) order by e.created_at desc",
                (rs, i) -> summary(rs), termId, termId);
    }

    public ExamSummary exam(UUID id) {
        return jdbc.query(EXAM_SELECT + " where e.id = ?", (rs, i) -> summary(rs), id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Exam"));
    }

    private static ExamSummary summary(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ExamSummary((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                rs.getBigDecimal(7), rs.getBoolean(8), rs.getInt(9), rs.getInt(10),
                rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(), rs.getLong(12));
    }

    static final String PAPER_SELECT = """
            select p.id, p.exam_id, p.offering_id, p.subject_id, sub.code, sub.name, p.section_id,
                   coalesce(pr.code || ' ' || b.name || ' · ' || sec.name, 'All backlog students'),
                   st.full_name, p.exam_date, p.start_time, p.duration_min, p.room_id, r.code, p.max_marks, p.credits, p.status,
                   (select count(*) from exam_eligibility x where x.paper_id = p.id and x.eligible),
                   (select count(*) from exam_eligibility x where x.paper_id = p.id and not x.eligible),
                   (select count(*) from mark_entries m where m.paper_id = p.id and (m.marks is not null or m.absent)),
                   p.moderation_note, p.version
            from exam_papers p join subjects sub on sub.id = p.subject_id left join sections sec on sec.id = p.section_id
            left join batches b on b.id = sec.batch_id left join programs pr on pr.id = b.program_id
            left join course_offerings o on o.id = p.offering_id left join staff st on st.id = o.staff_id left join rooms r on r.id = p.room_id
            """;

    public List<PaperView> papers(UUID examId) {
        return jdbc.query(PAPER_SELECT + " where p.exam_id = ? order by p.exam_date nulls last, p.start_time, sub.code, sec.name",
                (rs, i) -> paper(rs), examId);
    }

    public PaperView paper(UUID paperId) {
        return jdbc.query(PAPER_SELECT + " where p.id = ?", (rs, i) -> paper(rs), paperId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Paper"));
    }

    private static PaperView paper(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PaperView((UUID) rs.getObject(1), (UUID) rs.getObject(2), (UUID) rs.getObject(3), (UUID) rs.getObject(4), rs.getString(5),
                rs.getString(6), (UUID) rs.getObject(7), rs.getString(8), rs.getString(9),
                rs.getDate(10) == null ? null : rs.getDate(10).toLocalDate(), rs.getTime(11) == null ? null : rs.getTime(11).toLocalTime(),
                rs.getInt(12), (UUID) rs.getObject(13), rs.getString(14), rs.getBigDecimal(15), rs.getBigDecimal(16), rs.getString(17),
                rs.getInt(18), rs.getInt(19), rs.getInt(20), rs.getString(21), rs.getLong(22));
    }

    public List<GradeRuleView> gradeRules() {
        List<GradeRuleView> out = new ArrayList<>();
        jdbc.query("select id, name, version_no, pass_percent, decimals, active from grade_rules order by name, version_no desc", rs -> {
            UUID id = (UUID) rs.getObject(1);
            out.add(new GradeRuleView(id, rs.getString(2), rs.getInt(3), rs.getBigDecimal(4), rs.getInt(5), rs.getBoolean(6), bands(id)));
        });
        return out;
    }

    List<GradeBand> bands(UUID ruleId) {
        return jdbc.query("select grade, min_percent, grade_point, passing from grade_bands where grade_rule_id = ? order by min_percent desc",
                (rs, i) -> new GradeBand(rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBoolean(4)), ruleId);
    }

    /** Grade computed under one rule version: percent rounded HALF_UP to the rule's decimals; first band at or below it. */
    record Graded(BigDecimal percent, String grade, BigDecimal gradePoint, boolean passed, String status) {
    }

    Graded grade(UUID ruleId, BigDecimal marks, BigDecimal maxMarks, boolean absent, boolean eligible) {
        if (!eligible) return new Graded(null, "NE", BigDecimal.ZERO, false, "NOT_ELIGIBLE");
        if (absent || marks == null) return new Graded(null, "AB", BigDecimal.ZERO, false, "ABSENT");
        Map<String, Object> rule = jdbc.queryForMap("select pass_percent, decimals from grade_rules where id = ?", ruleId);
        BigDecimal pct = marks.multiply(BigDecimal.valueOf(100)).divide(maxMarks, (Integer) rule.get("decimals"), RoundingMode.HALF_UP);
        for (GradeBand b : bands(ruleId)) {
            if (pct.compareTo(b.minPercent()) >= 0) {
                boolean passed = b.passing() && pct.compareTo((BigDecimal) rule.get("pass_percent")) >= 0;
                return new Graded(pct, passed ? b.grade() : (b.passing() ? "F" : b.grade()), passed ? b.gradePoint() : BigDecimal.ZERO, passed,
                        passed ? "PASS" : "FAIL");
            }
        }
        return new Graded(pct, "F", BigDecimal.ZERO, false, "FAIL");
    }
}
