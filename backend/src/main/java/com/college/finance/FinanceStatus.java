package com.college.finance;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Read-only finance contract for other modules (docs/WORK_SPLIT.md "cross-track contracts"): whether a student has
 * overdue fees and how much is outstanding. No permission checks; callers decide what to show.
 */
@Component
public class FinanceStatus {

    private final JdbcTemplate jdbc;

    public FinanceStatus(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean hasOverdueDues(UUID studentId) {
        return overdueAmount(studentId).signum() > 0;
    }

    public BigDecimal overdueAmount(UUID studentId) {
        BigDecimal v = jdbc.queryForObject("""
                select coalesce(sum(amount - paid_amount - concession_amount), 0) from fee_obligations
                where student_id = ? and status in ('OPEN','PARTIAL') and due_date < current_date
                """, BigDecimal.class, studentId);
        return v == null ? BigDecimal.ZERO : v;
    }

    public BigDecimal outstanding(UUID studentId) {
        BigDecimal v = jdbc.queryForObject("""
                select coalesce(sum(amount - paid_amount - concession_amount), 0) from fee_obligations
                where student_id = ? and status in ('OPEN','PARTIAL')
                """, BigDecimal.class, studentId);
        return v == null ? BigDecimal.ZERO : v;
    }
}
