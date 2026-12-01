package com.college.payroll;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Payroll (PLAN.md section 5): effective-dated salary structures, monthly pay runs prepared by HR, approved by the
 * principal (PAYROLL_RUN route) and then marked paid. Payslips are computed from the structure in force on the first
 * of the month, less loss-of-pay days from approved LOP leave. Deduction rates (PF, professional tax, TDS) are
 * configuration per staff member, not legal advice: they must be verified for the institution's jurisdiction.
 */
@Service
@Transactional
public class PayrollService {

    static final String REQUEST_TYPE = "PAYROLL_RUN";
    static final String SUBJECT = "PayrollRun";

    public record StructureInput(@NotNull UUID staffId, @NotNull LocalDate effectiveFrom, @NotNull @DecimalMin("0") BigDecimal basic,
                                 @DecimalMin("0") BigDecimal hra, @DecimalMin("0") BigDecimal da, @DecimalMin("0") BigDecimal otherAllowances,
                                 @DecimalMin("0") @DecimalMax("100") BigDecimal pfPercent, @DecimalMin("0") BigDecimal professionalTax,
                                 @DecimalMin("0") @DecimalMax("100") BigDecimal tdsPercent) {
    }

    public record Structure(UUID id, UUID staffId, String staffName, String employeeNo, LocalDate effectiveFrom, BigDecimal basic, BigDecimal hra,
                            BigDecimal da, BigDecimal otherAllowances, BigDecimal pfPercent, BigDecimal professionalTax, BigDecimal tdsPercent) {
    }

    public record RunInput(@NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String period) {
    }

    public record PaidInput(@NotNull LocalDate paidOn, @NotBlank @Size(max = 100) String reference) {
    }

    public record Payslip(UUID id, UUID runId, String period, String runStatus, UUID staffId, String staffName, String employeeNo, String department,
                          int daysInMonth, BigDecimal lopDays, BigDecimal basic, BigDecimal hra, BigDecimal da, BigDecimal otherAllowances,
                          BigDecimal gross, BigDecimal lopDeduction, BigDecimal pf, BigDecimal professionalTax, BigDecimal tds, BigDecimal net) {
    }

    public record Run(UUID id, String period, String status, BigDecimal totalGross, BigDecimal totalNet, int staffCount, UUID approvalRequestId,
                      String preparedByName, LocalDate paidOn, String paymentReference, List<String> missingStructures, List<Payslip> payslips) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final ApprovalService approvals;
    private final AuditService audit;
    private final NotificationService notifications;

    public PayrollService(JdbcTemplate jdbc, CurrentUser currentUser, @Lazy ApprovalService approvals, AuditService audit, NotificationService notifications) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.approvals = approvals;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ================================================================== salary structures

    @Transactional(readOnly = true)
    public List<Structure> structures() {
        currentUser.require("payroll.manage");
        return jdbc.query("""
                select distinct on (ss.staff_id) ss.*, s.full_name, s.employee_no from salary_structures ss join staff s on s.id = ss.staff_id
                where ss.effective_from <= current_date order by ss.staff_id, ss.effective_from desc
                """, (rs, i) -> structure(rs)).stream().sorted((a, b) -> a.staffName().compareTo(b.staffName())).toList();
    }

    public Structure saveStructure(StructureInput in) {
        AuthContext ctx = currentUser.require("payroll.manage");
        if (jdbc.queryForList("select id from staff where id = ?", UUID.class, in.staffId()).isEmpty()) throw ApiException.notFound("Staff");
        // A structure already used by an approved run cannot be replaced for that month.
        Integer locked = jdbc.queryForObject("""
                select count(*) from payslips p join payroll_runs r on r.id = p.run_id where p.staff_id = ? and r.status in ('APPROVED','PAID')
                  and to_date(r.period || '-01', 'YYYY-MM-DD') >= ?
                """, Integer.class, in.staffId(), in.effectiveFrom().withDayOfMonth(1));
        if (locked != null && locked > 0) throw ApiException.rule("period_locked", "An approved pay run already covers that date; choose a later effective date");
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into salary_structures (id, staff_id, effective_from, basic, hra, da, other_allowances, pf_percent, professional_tax, tds_percent,
                      created_by, created_at) values (?,?,?,?,?,?,?,?,?,?,?, now())
                    """, id, in.staffId(), in.effectiveFrom(), in.basic(), nz(in.hra()), nz(in.da()), nz(in.otherAllowances()),
                    in.pfPercent() == null ? new BigDecimal("12") : in.pfPercent(), nz(in.professionalTax()), nz(in.tdsPercent()), ctx.userId());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_structure", "A structure with this effective date already exists for this person");
        }
        audit.record("payroll.structure_save", "Staff", in.staffId(), "from " + in.effectiveFrom());
        return jdbc.query("select ss.*, s.full_name, s.employee_no from salary_structures ss join staff s on s.id = ss.staff_id where ss.id = ?",
                (rs, i) -> structure(rs), id).get(0);
    }

    // ================================================================== runs

    /** Prepares (or recomputes, while still a draft or returned) the run for a month. */
    public Run prepare(RunInput in) {
        AuthContext ctx = currentUser.require("payroll.manage");
        YearMonth month;
        try {
            month = YearMonth.parse(in.period());
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("invalid_period", "Use YYYY-MM");
        }
        if (month.isAfter(YearMonth.now().plusMonths(1))) throw ApiException.rule("future_period", "Pay runs can be prepared for the current or next month only");
        Map<String, Object> existing = jdbc.queryForList("select * from payroll_runs where period = ? for update", in.period()).stream().findFirst().orElse(null);
        UUID runId;
        if (existing == null) {
            runId = UUID.randomUUID();
            jdbc.update("insert into payroll_runs (id, period, prepared_by, created_at, updated_at) values (?,?,?, now(), now())", runId, in.period(), ctx.userId());
        } else {
            runId = (UUID) existing.get("id");
            if (!"DRAFT".equals(existing.get("status"))) throw ApiException.conflict("not_draft", "The " + in.period() + " run is " + ((String) existing.get("status")).toLowerCase().replace('_', ' '));
            jdbc.update("delete from payslips where run_id = ?", runId);
        }
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth();
        int days = month.lengthOfMonth();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select s.id staff_id, ss.* from staff s
                join lateral (select * from salary_structures x where x.staff_id = s.id and x.effective_from <= ? order by x.effective_from desc limit 1) ss on true
                where s.joining_date <= ? and (s.exit_date is null or s.exit_date >= ?) and s.status in ('ACTIVE','EXITING')
                """, first, last, first);
        BigDecimal totalGross = BigDecimal.ZERO;
        BigDecimal totalNet = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            UUID staff = (UUID) r.get("staff_id");
            BigDecimal lop = lopDays(staff, first, last);
            BigDecimal basic = (BigDecimal) r.get("basic");
            BigDecimal hra = (BigDecimal) r.get("hra");
            BigDecimal da = (BigDecimal) r.get("da");
            BigDecimal other = (BigDecimal) r.get("other_allowances");
            BigDecimal gross = basic.add(hra).add(da).add(other);
            BigDecimal lopDeduction = gross.multiply(lop).divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);
            BigDecimal earned = gross.subtract(lopDeduction);
            BigDecimal factor = BigDecimal.ONE.subtract(lop.divide(BigDecimal.valueOf(days), 6, RoundingMode.HALF_UP));
            BigDecimal pf = basic.add(da).multiply(factor).multiply((BigDecimal) r.get("pf_percent")).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            BigDecimal pt = ((BigDecimal) r.get("professional_tax")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal tds = earned.multiply((BigDecimal) r.get("tds_percent")).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            BigDecimal net = earned.subtract(pf).subtract(pt).subtract(tds).max(BigDecimal.ZERO);
            jdbc.update("""
                    insert into payslips (id, run_id, staff_id, days_in_month, lop_days, basic, hra, da, other_allowances, gross, lop_deduction, pf, professional_tax, tds, net)
                    values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), runId, staff, days, lop, basic, hra, da, other, gross, lopDeduction, pf, pt, tds, net);
            totalGross = totalGross.add(gross);
            totalNet = totalNet.add(net);
        }
        jdbc.update("update payroll_runs set total_gross = ?, total_net = ?, staff_count = ?, updated_at = now(), version = version + 1 where id = ?",
                totalGross, totalNet, rows.size(), runId);
        audit.record("payroll.prepare", SUBJECT, runId, in.period() + ": " + rows.size() + " payslips");
        return run(ctx, runId, true);
    }

    /** Sends a draft run to the principal (PAYROLL_RUN route). */
    public Run submit(UUID runId) {
        AuthContext ctx = currentUser.require("payroll.manage");
        Map<String, Object> r = lock(runId);
        if (!"DRAFT".equals(r.get("status"))) throw ApiException.conflict("not_draft", "Only draft runs can be submitted");
        if (((Number) r.get("staff_count")).intValue() == 0) throw ApiException.rule("empty_run", "The run has no payslips");
        ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, "Payroll " + r.get("period"), null, (BigDecimal) r.get("total_net"),
                Map.of("description", r.get("staff_count") + " staff, net " + r.get("total_net")), SUBJECT, runId);
        jdbc.update("update payroll_runs set status = 'IN_APPROVAL', approval_request_id = ?, updated_at = now(), version = version + 1 where id = ? and status = 'DRAFT'",
                ar.getId(), runId);
        audit.record("payroll.submit", SUBJECT, runId, (String) r.get("period"));
        return run(ctx, runId, true);
    }

    public Run markPaid(UUID runId, PaidInput in) {
        AuthContext ctx = currentUser.require("payroll.manage");
        Map<String, Object> r = lock(runId);
        if (!"APPROVED".equals(r.get("status"))) throw ApiException.rule("not_approved", "Only approved runs can be marked paid");
        jdbc.update("update payroll_runs set status = 'PAID', paid_on = ?, payment_reference = ?, updated_at = now(), version = version + 1 where id = ?",
                in.paidOn(), in.reference().trim(), runId);
        audit.record("payroll.paid", SUBJECT, runId, in.reference());
        return run(ctx, runId, true);
    }

    void onDecision(UUID runId, String outcome) {
        String status = switch (outcome) {
            case "APPROVED" -> "APPROVED";
            case "REJECTED", "RETURNED", "CANCELLED" -> "DRAFT";
            case "REVOKED" -> "CANCELLED";
            default -> null;
        };
        if (status == null) return;
        int n = jdbc.update("update payroll_runs set status = ?, updated_at = now(), version = version + 1 where id = ? and status in ('IN_APPROVAL','APPROVED')",
                status, runId);
        if (n == 0) return;
        if ("APPROVED".equals(status)) {
            String period = jdbc.queryForObject("select period from payroll_runs where id = ?", String.class, runId);
            List<UUID> users = jdbc.queryForList("""
                    select s.user_id from payslips p join staff s on s.id = p.staff_id where p.run_id = ? and s.user_id is not null
                    """, UUID.class, runId);
            notifications.notifyAll(users, "payroll", "Payslip for " + period + " is available", null, "/payslips");
        }
    }

    @Transactional(readOnly = true)
    public List<Run> runs() {
        AuthContext ctx = currentUser.require("payroll.view");
        return jdbc.queryForList("select id from payroll_runs order by period desc limit 36", UUID.class).stream().map(id -> run(ctx, id, false)).toList();
    }

    @Transactional(readOnly = true)
    public Run detail(UUID id) {
        return run(currentUser.require("payroll.view"), id, true);
    }

    /** The signed-in staff member's payslips from approved or paid runs only. */
    @Transactional(readOnly = true)
    public List<Payslip> mine() {
        AuthContext ctx = currentUser.get();
        return jdbc.query(payslipSql() + " where s.user_id = ? and r.status in ('APPROVED','PAID') order by r.period desc", (rs, i) -> payslip(rs), ctx.userId());
    }

    // ================================================================== helpers

    /** Days of approved leave-without-pay in the month (half days count as 0.5). */
    private BigDecimal lopDays(UUID staffId, LocalDate first, LocalDate last) {
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> l : jdbc.queryForList("""
                select l.start_date, l.end_date, l.days from leave_requests l join leave_types t on t.id = l.leave_type_id
                where l.staff_id = ? and t.code = 'LOP' and l.status = 'APPROVED' and l.start_date <= ? and l.end_date >= ?
                """, staffId, last, first)) {
            LocalDate s = ((java.sql.Date) l.get("start_date")).toLocalDate();
            LocalDate e = ((java.sql.Date) l.get("end_date")).toLocalDate();
            BigDecimal days = (BigDecimal) l.get("days");
            long span = java.time.temporal.ChronoUnit.DAYS.between(s, e) + 1;
            LocalDate from = s.isBefore(first) ? first : s;
            LocalDate to = e.isAfter(last) ? last : e;
            long inMonth = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
            total = total.add(span == inMonth ? days : days.multiply(BigDecimal.valueOf(inMonth)).divide(BigDecimal.valueOf(span), 1, RoundingMode.HALF_UP));
        }
        return total;
    }

    private Run run(AuthContext ctx, UUID id, boolean withSlips) {
        Map<String, Object> r = jdbc.queryForList("""
                select r.*, u.display_name preparer from payroll_runs r join users u on u.id = r.prepared_by where r.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Pay run"));
        List<Payslip> slips = withSlips ? jdbc.query(payslipSql() + " where p.run_id = ? order by s.full_name", (rs, i) -> payslip(rs), id) : List.of();
        YearMonth m = YearMonth.parse((String) r.get("period"));
        List<String> missing = withSlips ? jdbc.queryForList("""
                select s.full_name from staff s where s.status in ('ACTIVE','EXITING') and s.joining_date <= ?
                  and not exists (select 1 from salary_structures x where x.staff_id = s.id and x.effective_from <= ?) order by s.full_name
                """, String.class, m.atEndOfMonth(), m.atDay(1)) : List.of();
        return new Run(id, (String) r.get("period"), (String) r.get("status"), (BigDecimal) r.get("total_gross"), (BigDecimal) r.get("total_net"),
                ((Number) r.get("staff_count")).intValue(), (UUID) r.get("approval_request_id"), (String) r.get("preparer"),
                r.get("paid_on") == null ? null : ((java.sql.Date) r.get("paid_on")).toLocalDate(), (String) r.get("payment_reference"), missing, slips);
    }

    private Map<String, Object> lock(UUID id) {
        return jdbc.queryForList("select * from payroll_runs where id = ? for update", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Pay run"));
    }

    private static String payslipSql() {
        return """
                select p.*, r.period, r.status run_status, s.full_name, s.employee_no, d.name dept from payslips p join payroll_runs r on r.id = p.run_id
                join staff s on s.id = p.staff_id join departments d on d.id = s.department_id
                """;
    }

    private static Payslip payslip(ResultSet rs) throws SQLException {
        return new Payslip(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class), rs.getString("period"), rs.getString("run_status"),
                rs.getObject("staff_id", UUID.class), rs.getString("full_name"), rs.getString("employee_no"), rs.getString("dept"), rs.getInt("days_in_month"),
                rs.getBigDecimal("lop_days"), rs.getBigDecimal("basic"), rs.getBigDecimal("hra"), rs.getBigDecimal("da"), rs.getBigDecimal("other_allowances"),
                rs.getBigDecimal("gross"), rs.getBigDecimal("lop_deduction"), rs.getBigDecimal("pf"), rs.getBigDecimal("professional_tax"),
                rs.getBigDecimal("tds"), rs.getBigDecimal("net"));
    }

    private static Structure structure(ResultSet rs) throws SQLException {
        return new Structure(rs.getObject("id", UUID.class), rs.getObject("staff_id", UUID.class), rs.getString("full_name"), rs.getString("employee_no"),
                rs.getObject("effective_from", LocalDate.class), rs.getBigDecimal("basic"), rs.getBigDecimal("hra"), rs.getBigDecimal("da"),
                rs.getBigDecimal("other_allowances"), rs.getBigDecimal("pf_percent"), rs.getBigDecimal("professional_tax"), rs.getBigDecimal("tds_percent"));
    }

    private static BigDecimal nz(BigDecimal b) {
        return b == null ? BigDecimal.ZERO : b;
    }

    /** PAYROLL_RUN outcome → run status. */
    @Component
    public static class PayrollApproval implements ApprovalEffectHandler {
        private final PayrollService service;

        public PayrollApproval(@Lazy PayrollService service) {
            this.service = service;
        }

        @Override
        public String requestType() {
            return REQUEST_TYPE;
        }

        @Override
        public void onApproved(ApprovalRequest r) {
            apply(r, "APPROVED");
        }

        @Override
        public void onRejected(ApprovalRequest r) {
            apply(r, "REJECTED");
        }

        @Override
        public void onReturned(ApprovalRequest r) {
            apply(r, "RETURNED");
        }

        @Override
        public void onCancelled(ApprovalRequest r) {
            apply(r, "CANCELLED");
        }

        @Override
        public void onRevoked(ApprovalRequest r) {
            apply(r, "REVOKED");
        }

        private void apply(ApprovalRequest r, String outcome) {
            if (SUBJECT.equals(r.getSubjectType()) && r.getSubjectId() != null) service.onDecision(r.getSubjectId(), outcome);
        }
    }
}
