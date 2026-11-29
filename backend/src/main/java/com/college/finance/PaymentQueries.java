package com.college.finance;

import com.college.finance.FinanceDtos.PaymentView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read model for payments (shared by the account view, payment screens and reconciliation). */
@Component
public class PaymentQueries {

    static final String SELECT = """
            select p.id, p.student_id, s.full_name, p.amount, p.currency, p.method, p.provider, p.provider_ref, p.status, p.failure_reason,
                   p.reference_note, r.receipt_no, r.id, p.sandbox, p.reconciled, p.created_at, p.completed_at,
                   (select coalesce(sum(amount), 0) from refunds f where f.payment_id = p.id and f.status = 'APPROVED')
            from payments p join students s on s.id = p.student_id left join receipts r on r.payment_id = p.id
            """;

    private final JdbcTemplate jdbc;

    public PaymentQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PaymentView> forStudent(UUID studentId) {
        return jdbc.query(SELECT + " where p.student_id = ? order by p.created_at desc", PaymentQueries::map, studentId);
    }

    public Optional<PaymentView> byId(UUID id) {
        return jdbc.query(SELECT + " where p.id = ?", PaymentQueries::map, id).stream().findFirst();
    }

    public List<PaymentView> search(String status, java.time.Instant from, java.time.Instant to) {
        return jdbc.query(SELECT + """
                 where (cast(? as text) is null or p.status = cast(? as text))
                   and coalesce(p.completed_at, p.created_at) >= ? and coalesce(p.completed_at, p.created_at) < ?
                 order by coalesce(p.completed_at, p.created_at) desc limit 500
                """, PaymentQueries::map, status, status, java.sql.Timestamp.from(from), java.sql.Timestamp.from(to));
    }

    static PaymentView map(ResultSet rs, int i) throws SQLException {
        return new PaymentView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12),
                (UUID) rs.getObject(13), rs.getBoolean(14), rs.getBoolean(15), rs.getTimestamp(16).toInstant(),
                rs.getTimestamp(17) == null ? null : rs.getTimestamp(17).toInstant(), rs.getBigDecimal(18));
    }
}
