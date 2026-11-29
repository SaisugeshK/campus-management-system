package com.college.finance;

import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.finance.FinanceDtos.RefundInput;
import com.college.finance.FinanceDtos.RefundView;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Refunds need approval (REFUND route: accounts review → principal). Approval posts a REFUND ledger entry and reopens
 * the fees the refunded payment had settled, latest due date first.
 */
@Service
@Transactional
public class RefundService {

    static final String REQUEST_TYPE = "REFUND";
    static final String SUBJECT = "Refund";

    private final Ledger ledger;
    private final ApprovalService approvals;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;

    public RefundService(Ledger ledger, ApprovalService approvals, CurrentUser currentUser, AuditService audit,
                         NotificationService notifications, JdbcTemplate jdbc) {
        this.ledger = ledger;
        this.approvals = approvals;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.jdbc = jdbc;
    }

    public RefundView request(RefundInput in) {
        AuthContext ctx = currentUser.require("fees.manage");
        Map<String, Object> p = jdbc.queryForList("select student_id, amount, currency, status, provider_ref from payments where id = ? for update", in.paymentId())
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Payment"));
        if (!"SUCCEEDED".equals(p.get("status"))) throw ApiException.rule("not_paid", "Only successful payments can be refunded");
        BigDecimal committed = jdbc.queryForObject("select coalesce(sum(amount), 0) from refunds where payment_id = ? and status in ('PENDING','APPROVED')",
                BigDecimal.class, in.paymentId());
        BigDecimal available = ((BigDecimal) p.get("amount")).subtract(committed);
        if (in.amount().compareTo(available) > 0) throw ApiException.rule("exceeds_payment", "At most " + available + " can still be refunded from this payment");
        UUID id = UUID.randomUUID();
        UUID studentId = (UUID) p.get("student_id");
        jdbc.update("""
                insert into refunds (id, payment_id, student_id, amount, reason, status, requested_by, created_at, updated_at)
                values (?,?,?,?,?, 'PENDING', ?, now(), now())
                """, id, in.paymentId(), studentId, in.amount(), in.reason().trim(), ctx.userId());
        String name = jdbc.queryForObject("select full_name from students where id = ?", String.class, studentId);
        ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, "Refund " + in.amount() + " " + p.get("currency") + " to " + name, null,
                in.amount(), Map.of("description", in.reason().trim()), SUBJECT, id);
        jdbc.update("update refunds set approval_request_id = ? where id = ?", ar.getId(), id);
        audit.record("refund.request", SUBJECT, id, in.amount() + ": " + in.reason());
        return view(id);
    }

    /** Effect of the REFUND approval route. */
    void onDecision(UUID refundId, String outcome) {
        List<Map<String, Object>> rows = jdbc.queryForList("select payment_id, student_id, amount, status from refunds where id = ? for update", refundId);
        if (rows.isEmpty() || !"PENDING".equals(rows.get(0).get("status"))) return;
        Map<String, Object> r = rows.get(0);
        if (!"APPROVED".equals(outcome)) {
            jdbc.update("update refunds set status = ?, updated_at = now(), version = version + 1 where id = ?",
                    "REJECTED".equals(outcome) ? "REJECTED" : "CANCELLED", refundId);
            return;
        }
        UUID paymentId = (UUID) r.get("payment_id");
        UUID studentId = (UUID) r.get("student_id");
        BigDecimal amount = (BigDecimal) r.get("amount");
        String currency = jdbc.queryForObject("select currency from payments where id = ?", String.class, paymentId);
        ledger.post(studentId, "REFUND", amount, currency, null, paymentId, refundId, "Refund approved", null);
        // Reopen the fees this payment settled, latest due first, up to the refunded amount.
        BigDecimal left = amount;
        for (Map<String, Object> a : jdbc.queryForList("""
                select a.obligation_id, a.amount from payment_allocations a join fee_obligations o on o.id = a.obligation_id
                where a.payment_id = ? order by o.due_date desc
                """, paymentId)) {
            if (left.signum() <= 0) break;
            UUID ob = (UUID) a.get("obligation_id");
            ledger.lockOutstanding(ob);
            BigDecimal paid = jdbc.queryForObject("select paid_amount from fee_obligations where id = ?", BigDecimal.class, ob);
            BigDecimal back = left.min((BigDecimal) a.get("amount")).min(paid);
            if (back.signum() > 0) {
                ledger.adjust(ob, back.negate(), BigDecimal.ZERO);
                left = left.subtract(back);
            }
        }
        jdbc.update("update refunds set status = 'APPROVED', processed_at = now(), updated_at = now(), version = version + 1 where id = ?", refundId);
        audit.recordAs(null, "refund.approve", SUBJECT, refundId, amount + " " + currency);
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId)
                .forEach(u -> notifications.notify(u, "fees", "Refund approved: " + amount + " " + currency, null, "/fees/me"));
    }

    RefundView view(UUID id) {
        return jdbc.query("""
                select id, payment_id, amount, reason, status, approval_request_id, created_at, processed_at from refunds where id = ?
                """, (rs, i) -> new RefundView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getBigDecimal(3), rs.getString(4), rs.getString(5),
                (UUID) rs.getObject(6), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant()), id)
                .stream().findFirst().orElseThrow();
    }
}
