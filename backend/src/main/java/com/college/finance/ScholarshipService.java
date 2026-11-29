package com.college.finance;

import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.finance.FinanceDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Scholarship schemes and applications. Finance staff recommend an amount, which goes through the SCHOLARSHIP
 * approval route; an approved award is applied as concessions against the student's outstanding fees (tuition first).
 */
@Service
@Transactional
public class ScholarshipService {

    static final String REQUEST_TYPE = "SCHOLARSHIP";
    static final String SUBJECT = "ScholarshipApplication";

    private final Ledger ledger;
    private final ApprovalService approvals;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public ScholarshipService(Ledger ledger, ApprovalService approvals, CurrentUser currentUser, AuditService audit,
                              NotificationService notifications, JdbcTemplate jdbc, AppProperties props) {
        this.ledger = ledger;
        this.approvals = approvals;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== schemes

    @Transactional(readOnly = true)
    public List<SchemeView> schemes() {
        AuthContext ctx = currentUser.get();
        UUID student = myStudent(ctx);
        boolean reviewer = ctx.has("scholarships.review");
        if (student == null && !reviewer) throw ApiException.forbidden("Not allowed");
        LocalDate today = LocalDate.now(props.zone());
        return jdbc.query("""
                select s.id, s.name, s.description, s.academic_year_id, y.name, s.award_type, s.award_value, s.opens_on, s.closes_on, s.seats,
                  (select count(*) from scholarship_applications a where a.scheme_id = s.id and a.status = 'AWARDED'),
                  (select count(*) from scholarship_applications a where a.scheme_id = s.id),
                  s.status, (select a.status from scholarship_applications a where a.scheme_id = s.id and a.student_id = ?), s.version
                from scholarship_schemes s join academic_years y on y.id = s.academic_year_id
                where ? or s.status = 'OPEN' order by s.closes_on desc
                """, (rs, i) -> {
            LocalDate opens = rs.getDate(8).toLocalDate();
            LocalDate closes = rs.getDate(9).toLocalDate();
            boolean open = "OPEN".equals(rs.getString(13)) && !today.isBefore(opens) && !today.isAfter(closes);
            return new SchemeView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), (UUID) rs.getObject(4), rs.getString(5), rs.getString(6),
                    rs.getBigDecimal(7), opens, closes, (Integer) rs.getObject(10), rs.getInt(11), rs.getInt(12), rs.getString(13), open, rs.getString(14),
                    rs.getLong(15));
        }, student, reviewer);
    }

    public SchemeView saveScheme(UUID id, SchemeInput in) {
        AuthContext ctx = currentUser.require("scholarships.review");
        if (in.closesOn().isBefore(in.opensOn())) throw ApiException.badRequest("invalid_dates", "Closing date must not be before opening");
        if ("PERCENT".equals(in.awardType()) && in.awardValue().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw ApiException.badRequest("invalid_percent", "A percentage award cannot exceed 100");
        }
        String status = in.status() == null ? "OPEN" : in.status();
        if (id == null) {
            id = UUID.randomUUID();
            jdbc.update("""
                    insert into scholarship_schemes (id, name, description, academic_year_id, award_type, award_value, opens_on, closes_on, seats, status,
                                                     created_by, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, in.name().trim(), in.description(), in.academicYearId(), in.awardType(), in.awardValue(), in.opensOn(), in.closesOn(),
                    in.seats(), status, ctx.userId());
        } else if (jdbc.update("""
                update scholarship_schemes set name = ?, description = ?, academic_year_id = ?, award_type = ?, award_value = ?, opens_on = ?,
                  closes_on = ?, seats = ?, status = ?, updated_at = now(), version = version + 1 where id = ?
                """, in.name().trim(), in.description(), in.academicYearId(), in.awardType(), in.awardValue(), in.opensOn(), in.closesOn(),
                in.seats(), status, id) == 0) {
            throw ApiException.notFound("Scheme");
        }
        audit.record("scholarship_scheme.save", "ScholarshipScheme", id, in.name());
        UUID fid = id;
        return schemes().stream().filter(s -> s.id().equals(fid)).findFirst().orElseThrow();
    }

    // ================================================================== applications

    public ApplicationView apply(ApplyInput in) {
        AuthContext ctx = currentUser.get();
        UUID student = myStudent(ctx);
        if (student == null) throw ApiException.forbidden("Only students can apply");
        SchemeView scheme = schemes().stream().filter(s -> s.id().equals(in.schemeId())).findFirst().orElseThrow(() -> ApiException.notFound("Scheme"));
        if (!scheme.open()) throw ApiException.rule("scheme_closed", "Applications for this scheme are closed");
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into scholarship_applications (id, scheme_id, student_id, statement, status, created_at, updated_at)
                    values (?,?,?,?, 'SUBMITTED', now(), now())
                    """, id, in.schemeId(), student, in.statement().trim());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("already_applied", "You have already applied to this scheme");
        }
        audit.record("scholarship.apply", SUBJECT, id, scheme.name());
        return view(id);
    }

    @Transactional(readOnly = true)
    public List<ApplicationView> applications(UUID schemeId, String status) {
        AuthContext ctx = currentUser.get();
        UUID student = myStudent(ctx);
        boolean reviewer = ctx.has("scholarships.review");
        if (!reviewer && student == null) throw ApiException.forbidden("Not allowed");
        return jdbc.queryForList("""
                select a.id from scholarship_applications a where (? or a.student_id = ?)
                  and (cast(? as uuid) is null or a.scheme_id = ?) and (cast(? as text) is null or a.status = cast(? as text))
                order by a.created_at desc
                """, UUID.class, reviewer, student, schemeId, schemeId, status, status).stream().map(this::view).toList();
    }

    public ApplicationView withdraw(UUID id) {
        AuthContext ctx = currentUser.get();
        UUID student = myStudent(ctx);
        Map<String, Object> a = lock(id);
        if (student == null || !student.equals(a.get("student_id"))) throw ApiException.notFound("Application");
        if (!"SUBMITTED".equals(a.get("status"))) throw ApiException.rule("under_review", "An application under review cannot be withdrawn");
        jdbc.update("update scholarship_applications set status = 'WITHDRAWN', updated_at = now(), version = version + 1 where id = ?", id);
        return view(id);
    }

    /** Finance staff recommend an amount; the award then needs approval (finance review → principal). */
    public ApplicationView recommend(UUID id, RecommendInput in) {
        AuthContext ctx = currentUser.require("scholarships.review");
        Map<String, Object> a = lock(id);
        if (!"SUBMITTED".equals(a.get("status"))) throw ApiException.rule("invalid_state", "This application is already " + String.valueOf(a.get("status")).toLowerCase());
        BigDecimal max = maxAward(id);
        if (in.amount().compareTo(max) > 0) throw ApiException.rule("exceeds_scheme", "The scheme allows at most " + max + " for this student");
        Map<String, Object> scheme = jdbc.queryForMap("select s.name, s.seats from scholarship_schemes s where s.id = ? for update", a.get("scheme_id"));
        if (scheme.get("seats") != null) {
            Integer used = jdbc.queryForObject("select count(*) from scholarship_applications where scheme_id = ? and status in ('UNDER_REVIEW','AWARDED')",
                    Integer.class, a.get("scheme_id"));
            if (used != null && used >= (Integer) scheme.get("seats")) throw ApiException.rule("no_seats", "All seats of this scheme are taken");
        }
        String name = jdbc.queryForObject("select full_name from students where id = ?", String.class, a.get("student_id"));
        ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, scheme.get("name") + ": " + name + " (" + in.amount() + ")", null, in.amount(),
                Map.of("description", in.note() == null ? "Scholarship recommendation" : in.note()), SUBJECT, id);
        jdbc.update("""
                update scholarship_applications set status = 'UNDER_REVIEW', recommended_amount = ?, approval_request_id = ?, updated_at = now(), version = version + 1
                where id = ?
                """, in.amount(), ar.getId(), id);
        audit.record("scholarship.recommend", SUBJECT, id, in.amount().toPlainString(), Map.of("by", ctx.userId()));
        return view(id);
    }

    public ApplicationView reject(UUID id, String reason) {
        currentUser.require("scholarships.review");
        Map<String, Object> a = lock(id);
        if (!"SUBMITTED".equals(a.get("status"))) throw ApiException.rule("invalid_state", "Only submitted applications can be rejected here");
        jdbc.update("update scholarship_applications set status = 'REJECTED', decided_at = now(), updated_at = now(), version = version + 1 where id = ?", id);
        audit.record("scholarship.reject", SUBJECT, id, reason);
        notifyStudent((UUID) a.get("student_id"), "Scholarship application not successful", reason);
        return view(id);
    }

    /** Effect of the SCHOLARSHIP approval route: apply the award as concessions on outstanding fees. */
    void onDecision(UUID id, String outcome) {
        List<Map<String, Object>> rows = jdbc.queryForList("select student_id, status, recommended_amount from scholarship_applications where id = ? for update", id);
        if (rows.isEmpty() || !"UNDER_REVIEW".equals(rows.get(0).get("status"))) return;
        UUID studentId = (UUID) rows.get(0).get("student_id");
        if (!"APPROVED".equals(outcome)) {
            String status = "REJECTED".equals(outcome) ? "REJECTED" : "SUBMITTED";
            jdbc.update("update scholarship_applications set status = ?, decided_at = case when ? = 'REJECTED' then now() end, updated_at = now(), version = version + 1 where id = ?",
                    status, status, id);
            if ("REJECTED".equals(status)) notifyStudent(studentId, "Scholarship application not successful", null);
            return;
        }
        BigDecimal left = (BigDecimal) rows.get(0).get("recommended_amount");
        BigDecimal applied = BigDecimal.ZERO;
        for (Map<String, Object> o : jdbc.queryForList("""
                select o.id, o.currency from fee_obligations o join fee_heads h on h.id = o.fee_head_id
                where o.student_id = ? and o.status in ('OPEN','PARTIAL') order by (h.code = 'TUITION') desc, o.due_date
                """, studentId)) {
            if (left.signum() <= 0) break;
            UUID ob = (UUID) o.get("id");
            BigDecimal outstanding = ledger.lockOutstanding(ob);
            BigDecimal take = left.min(outstanding);
            if (take.signum() <= 0) continue;
            ledger.post(studentId, "CONCESSION", take.negate(), (String) o.get("currency"), ob, null, null, "Scholarship award", null);
            ledger.adjust(ob, BigDecimal.ZERO, take);
            left = left.subtract(take);
            applied = applied.add(take);
        }
        jdbc.update("""
                update scholarship_applications set status = 'AWARDED', awarded_amount = ?, decided_at = now(), updated_at = now(), version = version + 1 where id = ?
                """, applied, id);
        audit.recordAs(null, "scholarship.award", SUBJECT, id, "Applied " + applied + (left.signum() > 0 ? "; " + left + " not applied (no dues)" : ""));
        notifyStudent(studentId, "Scholarship awarded: " + applied, left.signum() > 0 ? "Applied to your outstanding fees" : null);
    }

    private BigDecimal maxAward(UUID applicationId) {
        Map<String, Object> s = jdbc.queryForMap("""
                select sc.award_type, sc.award_value, a.student_id, sc.academic_year_id from scholarship_applications a
                join scholarship_schemes sc on sc.id = a.scheme_id where a.id = ?
                """, applicationId);
        if ("FIXED".equals(s.get("award_type"))) return (BigDecimal) s.get("award_value");
        BigDecimal tuition = jdbc.queryForObject("""
                select coalesce(sum(o.amount), 0) from fee_obligations o join fee_heads h on h.id = o.fee_head_id
                left join fee_plans p on p.id = o.plan_id
                where o.student_id = ? and h.code = 'TUITION' and o.status <> 'CANCELLED' and (p.id is null or p.academic_year_id = ?)
                """, BigDecimal.class, s.get("student_id"), s.get("academic_year_id"));
        return tuition.multiply((BigDecimal) s.get("award_value")).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private ApplicationView view(UUID id) {
        return jdbc.query("""
                select a.id, a.scheme_id, s.name, a.student_id, st.full_name, st.roll_no, a.statement, a.status, a.recommended_amount, a.awarded_amount,
                       a.approval_request_id, a.created_at, a.decided_at
                from scholarship_applications a join scholarship_schemes s on s.id = a.scheme_id join students st on st.id = a.student_id where a.id = ?
                """, (rs, i) -> new ApplicationView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10), (UUID) rs.getObject(11),
                rs.getTimestamp(12).toInstant(), rs.getTimestamp(13) == null ? null : rs.getTimestamp(13).toInstant(), maxAward(id)), id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Application"));
    }

    private Map<String, Object> lock(UUID id) {
        return jdbc.queryForList("select scheme_id, student_id, status from scholarship_applications where id = ? for update", id).stream()
                .findFirst().orElseThrow(() -> ApiException.notFound("Application"));
    }

    private UUID myStudent(AuthContext ctx) {
        return jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
    }

    private void notifyStudent(UUID studentId, String title, String body) {
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId)
                .forEach(u -> notifications.notify(u, "fees", title, body, "/scholarships"));
    }
}
