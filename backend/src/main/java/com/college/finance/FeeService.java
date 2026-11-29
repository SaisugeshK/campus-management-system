package com.college.finance;

import com.college.finance.FinanceDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.students.Student;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Fee heads, fee plans with installments, generation of student obligations (exactly once per student and plan item),
 * ad-hoc charges, waivers, cancellations and the student account view. Every change of what a student owes is a
 * ledger entry; nothing is edited in place except the derived paid/concession totals.
 */
@Service
@Transactional
public class FeeService {

    private final Ledger ledger;
    private final PaymentQueries paymentQueries;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public FeeService(Ledger ledger, PaymentQueries paymentQueries, CurrentUser currentUser, AuditService audit,
                      NotificationService notifications, JdbcTemplate jdbc, AppProperties props) {
        this.ledger = ledger;
        this.paymentQueries = paymentQueries;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== heads

    @Transactional(readOnly = true)
    public List<FeeHeadView> heads() {
        currentUser.get();
        return jdbc.query("select id, code, name, refundable, active from fee_heads order by code",
                (rs, i) -> new FeeHeadView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBoolean(5)));
    }

    public FeeHeadView saveHead(UUID id, FeeHeadInput in) {
        currentUser.require("fees.manage");
        if (id == null) {
            id = UUID.randomUUID();
            try {
                jdbc.update("insert into fee_heads (id, code, name, refundable, active, created_at) values (?,?,?,?,?, now())",
                        id, in.code(), in.name().trim(), Boolean.TRUE.equals(in.refundable()), !Boolean.FALSE.equals(in.active()));
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw ApiException.conflict("duplicate_code", "A fee head with this code exists");
            }
        } else if (jdbc.update("update fee_heads set name = ?, refundable = ?, active = ? where id = ?", in.name().trim(),
                Boolean.TRUE.equals(in.refundable()), !Boolean.FALSE.equals(in.active()), id) == 0) {
            throw ApiException.notFound("Fee head");
        }
        audit.record("fee_head.save", "FeeHead", id, in.code());
        UUID fid = id;
        return heads().stream().filter(h -> h.id().equals(fid)).findFirst().orElseThrow();
    }

    // ================================================================== plans

    @Transactional(readOnly = true)
    public List<PlanView> plans() {
        currentUser.require("fees.manage");
        return jdbc.queryForList("select id from fee_plans order by created_at desc", UUID.class).stream().map(this::plan).toList();
    }

    @Transactional(readOnly = true)
    public PlanView plan(UUID id) {
        currentUser.require("fees.manage");
        List<PlanView> rows = jdbc.query("""
                select p.id, p.name, p.academic_year_id, y.name, p.program_id, pr.code, p.batch_id, pr2.code || ' ' || b.name, p.currency, p.status, p.version,
                  (select coalesce(sum(amount), 0) from fee_plan_items where plan_id = p.id),
                  (select count(distinct student_id) from fee_obligations where plan_id = p.id),
                  (select count(*) from fee_obligations where plan_id = p.id)
                from fee_plans p join academic_years y on y.id = p.academic_year_id left join programs pr on pr.id = p.program_id
                left join batches b on b.id = p.batch_id left join programs pr2 on pr2.id = b.program_id where p.id = ?
                """, (rs, i) -> new PlanView((UUID) rs.getObject(1), rs.getString(2), (UUID) rs.getObject(3), rs.getString(4),
                (UUID) rs.getObject(5), rs.getString(6), (UUID) rs.getObject(7), rs.getString(8), rs.getString(9), rs.getString(10),
                rs.getBigDecimal(12), rs.getInt(13), rs.getInt(14), items(id), rs.getLong(11)), id);
        return rows.stream().findFirst().orElseThrow(() -> ApiException.notFound("Fee plan"));
    }

    public PlanView createPlan(PlanInput in) {
        AuthContext ctx = currentUser.require("fees.manage");
        if (in.programId() == null && in.batchId() == null) throw ApiException.badRequest("scope_required", "Choose a program or a batch");
        UUID id = UUID.randomUUID();
        String currency = in.currency() == null ? jdbc.queryForObject("select currency from colleges order by created_at limit 1", String.class) : in.currency();
        jdbc.update("""
                insert into fee_plans (id, name, academic_year_id, program_id, batch_id, currency, status, created_by, created_at, updated_at)
                values (?,?,?,?,?,?, 'DRAFT', ?, now(), now())
                """, id, in.name().trim(), in.academicYearId(), in.programId(), in.batchId(), currency, ctx.userId());
        audit.record("fee_plan.create", "FeePlan", id, in.name());
        return plan(id);
    }

    public PlanView addItem(UUID planId, PlanItemInput in) {
        currentUser.require("fees.manage");
        requireDraft(planId);
        try {
            jdbc.update("""
                    insert into fee_plan_items (id, plan_id, fee_head_id, installment_no, amount, due_date, created_at) values (?,?,?,?,?,?, now())
                    """, UUID.randomUUID(), planId, in.feeHeadId(), in.installmentNo(), in.amount(), in.dueDate());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_item", "This fee head already has that installment");
        }
        audit.record("fee_plan.item_add", "FeePlan", planId, in.amount() + " due " + in.dueDate());
        return plan(planId);
    }

    public PlanView removeItem(UUID planId, UUID itemId) {
        currentUser.require("fees.manage");
        requireDraft(planId);
        if (jdbc.update("delete from fee_plan_items where id = ? and plan_id = ?", itemId, planId) == 0) throw ApiException.notFound("Plan item");
        return plan(planId);
    }

    public PlanView activate(UUID planId) {
        currentUser.require("fees.manage");
        requireDraft(planId);
        Integer items = jdbc.queryForObject("select count(*) from fee_plan_items where plan_id = ?", Integer.class, planId);
        if (items == null || items == 0) throw ApiException.rule("empty_plan", "Add fee items before activating");
        jdbc.update("update fee_plans set status = 'ACTIVE', updated_at = now(), version = version + 1 where id = ?", planId);
        audit.record("fee_plan.activate", "FeePlan", planId, "Activated");
        return plan(planId);
    }

    /** Creates obligations for every active student in the plan's scope. Safe to run again: existing ones are skipped. */
    public GenerateResult generate(UUID planId) {
        AuthContext ctx = currentUser.require("fees.manage");
        Map<String, Object> p = jdbc.queryForMap("select status, program_id, batch_id, currency, name from fee_plans where id = ? for update", planId);
        if (!"ACTIVE".equals(p.get("status"))) throw ApiException.rule("not_active", "Activate the plan before generating dues");
        List<UUID> studentIds = p.get("batch_id") != null
                ? jdbc.queryForList("select id from students where batch_id = ? and status = 'ACTIVE'", UUID.class, p.get("batch_id"))
                : jdbc.queryForList("select id from students where program_id = ? and status = 'ACTIVE'", UUID.class, p.get("program_id"));
        List<Map<String, Object>> items = jdbc.queryForList("""
                select i.id, i.fee_head_id, i.amount, i.due_date, i.installment_no, h.name from fee_plan_items i
                join fee_heads h on h.id = i.fee_head_id where i.plan_id = ? order by i.due_date
                """, planId);
        int created = 0;
        int existing = 0;
        String currency = (String) p.get("currency");
        for (UUID sid : studentIds) {
            for (Map<String, Object> it : items) {
                UUID oid = UUID.randomUUID();
                String desc = it.get("name") + (((Integer) it.get("installment_no")) > 1 ? " (installment " + it.get("installment_no") + ")" : "")
                        + " — " + p.get("name");
                int n = jdbc.update("""
                        insert into fee_obligations (id, student_id, plan_id, plan_item_id, fee_head_id, description, amount, currency, due_date,
                                                     status, created_at, updated_at)
                        values (?,?,?,?,?,?,?,?,?, 'OPEN', now(), now())
                        on conflict (student_id, plan_item_id) where plan_item_id is not null do nothing
                        """, oid, sid, planId, it.get("id"), it.get("fee_head_id"), desc, it.get("amount"), currency, it.get("due_date"));
                if (n == 1) {
                    ledger.post(sid, "CHARGE", (BigDecimal) it.get("amount"), currency, oid, null, null, desc, ctx.userId());
                    created++;
                } else {
                    existing++;
                }
            }
        }
        audit.record("fee_plan.generate", "FeePlan", planId, created + " obligations created, " + existing + " already existed");
        if (created > 0) {
            List<UUID> users = jdbc.queryForList("select user_id from students where id = any(?) and user_id is not null", UUID.class,
                    (Object) studentIds.toArray(new UUID[0]));
            notifications.notifyAll(users, "fees", "New fees due: " + p.get("name"), null, "/fees/me");
        }
        return new GenerateResult(studentIds.size(), created, existing);
    }

    // ================================================================== obligations

    public ObligationView charge(ChargeInput in) {
        AuthContext ctx = currentUser.require("fees.manage");
        Student s = ledger.student(in.studentId());
        String currency = jdbc.queryForObject("select currency from colleges order by created_at limit 1", String.class);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into fee_obligations (id, student_id, fee_head_id, description, amount, currency, due_date, status, created_at, updated_at)
                values (?,?,?,?,?,?,?, 'OPEN', now(), now())
                """, id, s.getId(), in.feeHeadId(), in.description().trim(), in.amount(), currency, in.dueDate());
        ledger.post(s.getId(), "CHARGE", in.amount(), currency, id, null, null, in.description().trim(), ctx.userId());
        audit.record("fee.charge", "FeeObligation", id, in.description() + " " + in.amount());
        return obligations(s.getId()).stream().filter(o -> o.id().equals(id)).findFirst().orElseThrow();
    }

    /** Waives what is still outstanding (a concession entry); paid amounts are untouched. */
    public ObligationView waive(UUID obligationId, String reason) {
        AuthContext ctx = currentUser.require("fees.manage");
        BigDecimal outstanding = ledger.lockOutstanding(obligationId);
        Map<String, Object> o = jdbc.queryForMap("select student_id, currency, status, description from fee_obligations where id = ?", obligationId);
        if ("CANCELLED".equals(o.get("status")) || outstanding.signum() <= 0) throw ApiException.rule("nothing_outstanding", "Nothing is outstanding on this fee");
        UUID studentId = (UUID) o.get("student_id");
        ledger.post(studentId, "CONCESSION", outstanding.negate(), (String) o.get("currency"), obligationId, null, null, "Waived: " + reason, ctx.userId());
        ledger.adjust(obligationId, BigDecimal.ZERO, outstanding);
        audit.record("fee.waive", "FeeObligation", obligationId, outstanding + ": " + reason);
        return obligations(studentId).stream().filter(x -> x.id().equals(obligationId)).findFirst().orElseThrow();
    }

    /** Cancels a charge raised in error. Only possible while nothing has been paid against it. */
    public ObligationView cancel(UUID obligationId, String reason) {
        AuthContext ctx = currentUser.require("fees.manage");
        ledger.lockOutstanding(obligationId);
        Map<String, Object> o = jdbc.queryForMap("select student_id, paid_amount, concession_amount, status from fee_obligations where id = ?", obligationId);
        if ("CANCELLED".equals(o.get("status"))) throw ApiException.conflict("already_cancelled", "Already cancelled");
        if (((BigDecimal) o.get("paid_amount")).signum() > 0 || ((BigDecimal) o.get("concession_amount")).signum() > 0) {
            throw ApiException.rule("has_payments", "Payments or concessions exist; refund or reverse them first");
        }
        UUID charge = jdbc.queryForObject("select id from ledger_entries where obligation_id = ? and entry_type = 'CHARGE'", UUID.class, obligationId);
        ledger.reverse(charge, "Cancelled: " + reason, ctx.userId());
        jdbc.update("update fee_obligations set status = 'CANCELLED', updated_at = now(), version = version + 1 where id = ?", obligationId);
        audit.record("fee.cancel", "FeeObligation", obligationId, reason);
        UUID studentId = (UUID) o.get("student_id");
        return obligations(studentId).stream().filter(x -> x.id().equals(obligationId)).findFirst().orElseThrow();
    }

    // ================================================================== account

    @Transactional(readOnly = true)
    public Account account(UUID studentId) {
        AuthContext ctx = currentUser.get();
        Student s = studentId == null ? jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream()
                .findFirst().map(ledger::student).orElseThrow(() -> ApiException.notFound("Student")) : ledger.student(studentId);
        ledger.requireView(ctx, s);
        List<ObligationView> obs = obligations(s.getId());
        String currency = obs.isEmpty() ? jdbc.queryForObject("select currency from colleges order by created_at limit 1", String.class) : obs.get(0).currency();
        Map<String, Object> sums = jdbc.queryForMap("""
                select coalesce(sum(amount) filter (where entry_type = 'CHARGE'), 0) charged,
                       coalesce(-sum(amount) filter (where entry_type = 'PAYMENT'), 0) paid,
                       coalesce(-sum(amount) filter (where entry_type = 'CONCESSION'), 0) concession,
                       coalesce(sum(amount), 0) balance
                from ledger_entries where student_id = ?
                """, s.getId());
        BigDecimal overdue = obs.stream().filter(ObligationView::overdue).map(ObligationView::outstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<LedgerView> entries = jdbc.query("""
                select id, entry_type, amount, currency, description, created_at from ledger_entries where student_id = ? order by created_at desc, id limit 200
                """, (rs, i) -> new LedgerView((UUID) rs.getObject(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4), rs.getString(5),
                rs.getTimestamp(6).toInstant()), s.getId());
        List<RefundView> refunds = jdbc.query("""
                select id, payment_id, amount, reason, status, approval_request_id, created_at, processed_at from refunds where student_id = ? order by created_at desc
                """, (rs, i) -> new RefundView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getBigDecimal(3), rs.getString(4), rs.getString(5),
                (UUID) rs.getObject(6), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant()), s.getId());
        return new Account(s.getId(), s.getFullName(), s.getRollNo(), currency, (BigDecimal) sums.get("charged"), (BigDecimal) sums.get("paid"),
                (BigDecimal) sums.get("concession"), (BigDecimal) sums.get("balance"), overdue, obs, paymentQueries.forStudent(s.getId()),
                refunds, entries, ledger.canPay(ctx, s), ctx.has("fees.manage"));
    }

    @Transactional(readOnly = true)
    public List<ObligationView> obligations(UUID studentId) {
        LocalDate today = LocalDate.now(props.zone());
        return jdbc.query("""
                select o.id, h.name, o.description, o.amount, o.paid_amount, o.concession_amount, o.amount - o.paid_amount - o.concession_amount,
                       o.currency, o.due_date, o.status
                from fee_obligations o join fee_heads h on h.id = o.fee_head_id where o.student_id = ? order by o.due_date, h.name
                """, (rs, i) -> {
            BigDecimal outstanding = rs.getBigDecimal(7);
            String status = rs.getString(10);
            LocalDate due = rs.getDate(9).toLocalDate();
            boolean live = "OPEN".equals(status) || "PARTIAL".equals(status);
            return new ObligationView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                    rs.getBigDecimal(6), live ? outstanding : BigDecimal.ZERO, rs.getString(8), due, live && due.isBefore(today), status);
        }, studentId);
    }

    @Transactional(readOnly = true)
    public List<DueRow> dues(boolean overdueOnly, String q) {
        currentUser.require("fees.manage");
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase() + "%";
        List<DueRow> out = new ArrayList<>();
        jdbc.query("""
                select s.id, s.roll_no, s.full_name, p.code || ' ' || b.name,
                       sum(o.amount - o.paid_amount - o.concession_amount),
                       coalesce(sum(o.amount - o.paid_amount - o.concession_amount) filter (where o.due_date < current_date), 0),
                       min(o.due_date)
                from fee_obligations o join students s on s.id = o.student_id join batches b on b.id = s.batch_id join programs p on p.id = b.program_id
                where o.status in ('OPEN','PARTIAL') and (cast(? as text) is null or lower(s.full_name) like cast(? as text) or lower(s.roll_no) like cast(? as text))
                group by s.id, s.roll_no, s.full_name, p.code, b.name
                having (not ? or coalesce(sum(o.amount - o.paid_amount - o.concession_amount) filter (where o.due_date < current_date), 0) > 0)
                order by 6 desc, 5 desc limit 500
                """, rs -> {
            out.add(new DueRow((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                    rs.getDate(7).toLocalDate()));
        }, like, like, like, overdueOnly);
        return out;
    }

    private List<PlanItemView> items(UUID planId) {
        return jdbc.query("""
                select i.id, i.fee_head_id, h.name, i.installment_no, i.amount, i.due_date from fee_plan_items i join fee_heads h on h.id = i.fee_head_id
                where i.plan_id = ? order by i.due_date, h.name
                """, (rs, i) -> new PlanItemView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getInt(4), rs.getBigDecimal(5),
                rs.getDate(6).toLocalDate()), planId);
    }

    private void requireDraft(UUID planId) {
        List<String> st = jdbc.queryForList("select status from fee_plans where id = ? for update", String.class, planId);
        if (st.isEmpty()) throw ApiException.notFound("Fee plan");
        if (!"DRAFT".equals(st.get(0))) throw ApiException.rule("not_draft", "Only draft plans can be changed; create a new plan for changes");
    }
}
