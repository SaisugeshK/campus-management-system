package com.college.finance;

import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.students.Student;
import com.college.students.StudentAccess;
import com.college.students.StudentRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Money primitives shared by fees, payments, refunds and scholarships: append-only ledger postings, obligation
 * balance recomputation, and who may see or pay a student's account. Callers hold the transaction.
 */
@Component
public class Ledger {

    private final JdbcTemplate jdbc;
    private final StudentRepository students;
    private final StudentAccess access;

    public Ledger(JdbcTemplate jdbc, StudentRepository students, StudentAccess access) {
        this.jdbc = jdbc;
        this.students = students;
        this.access = access;
    }

    /** Appends a ledger entry. Positive amounts increase what the student owes; negative amounts reduce it. */
    public UUID post(UUID studentId, String type, BigDecimal amount, String currency, UUID obligationId, UUID paymentId,
                     UUID refundId, String description, UUID createdBy) {
        if (amount.signum() == 0) throw new IllegalArgumentException("zero ledger amount");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into ledger_entries (id, student_id, entry_type, amount, currency, obligation_id, payment_id, refund_id,
                                            description, created_by, created_at)
                values (?,?,?,?,?,?,?,?,?,?, now())
                """, id, studentId, type, amount, currency, obligationId, paymentId, refundId, truncate(description), createdBy);
        return id;
    }

    /** Posts a REVERSAL that negates an earlier entry (each entry can be reversed once: unique constraint). */
    public UUID reverse(UUID entryId, String description, UUID createdBy) {
        var e = jdbc.queryForMap("select student_id, amount, currency, obligation_id, payment_id from ledger_entries where id = ?", entryId);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into ledger_entries (id, student_id, entry_type, amount, currency, obligation_id, payment_id, reverses_entry_id,
                                            description, created_by, created_at)
                values (?,?, 'REVERSAL', ?,?,?,?,?,?,?, now())
                """, id, e.get("student_id"), ((BigDecimal) e.get("amount")).negate(), e.get("currency"), e.get("obligation_id"),
                e.get("payment_id"), entryId, truncate(description), createdBy);
        return id;
    }

    /** Locks the obligation row and returns its outstanding amount. */
    public BigDecimal lockOutstanding(UUID obligationId) {
        return jdbc.queryForObject("""
                select amount - paid_amount - concession_amount from fee_obligations where id = ? for update
                """, BigDecimal.class, obligationId);
    }

    /** Adds to the paid / concession totals and recomputes the status. */
    public void adjust(UUID obligationId, BigDecimal paidDelta, BigDecimal concessionDelta) {
        jdbc.update("""
                update fee_obligations set paid_amount = paid_amount + ?, concession_amount = concession_amount + ?,
                  status = case
                    when status in ('CANCELLED') then status
                    when amount - (paid_amount + ?) - (concession_amount + ?) <= 0
                         then case when paid_amount + ? = 0 then 'WAIVED' else 'PAID' end
                    when (paid_amount + ?) + (concession_amount + ?) > 0 then 'PARTIAL'
                    else 'OPEN' end,
                  updated_at = now(), version = version + 1
                where id = ?
                """, paidDelta, concessionDelta, paidDelta, concessionDelta, paidDelta, paidDelta, concessionDelta, obligationId);
    }

    // ---------------------------------------------------------------- access

    public Student student(UUID id) {
        return students.findById(id).orElseThrow(() -> ApiException.notFound("Student"));
    }

    /** The student themself, a guardian allowed to see fees, or finance staff. Teachers do not see fees. */
    public boolean canView(AuthContext ctx, Student s) {
        if (ctx.has("fees.manage") || ctx.has("finance.reconcile")) return true;
        StudentAccess.Level level = access.level(ctx, s);
        return switch (level) {
            case SELF -> true;
            case GUARDIAN -> access.canViewArea(ctx, s, "fees");
            case COLLEGE -> ctx.hasCollegeWide("fees.view");
            default -> false;
        };
    }

    /** Who may pay online: the student or a guardian allowed to see fees. */
    public boolean canPay(AuthContext ctx, Student s) {
        StudentAccess.Level level = access.level(ctx, s);
        return level == StudentAccess.Level.SELF || (level == StudentAccess.Level.GUARDIAN && access.canViewArea(ctx, s, "fees"));
    }

    public void requireView(AuthContext ctx, Student s) {
        if (!canView(ctx, s)) throw ApiException.notFound("Student");
    }

    private static String truncate(String s) {
        return s == null ? "" : s.length() <= 300 ? s : s.substring(0, 300);
    }
}
