package com.college.finance;

import com.college.shared.config.AppProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Cross-module contract (docs/WORK_SPLIT.md): library fines, transport and hostel fees become fee obligations with a
 * ledger CHARGE, so they are paid, receipted and reconciled like any other fee. The calling module checks its own
 * permissions; this class only books the money.
 */
@Component
public class ModuleCharges {

    private final JdbcTemplate jdbc;
    private final Ledger ledger;
    private final AppProperties props;

    public ModuleCharges(JdbcTemplate jdbc, Ledger ledger, AppProperties props) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.props = props;
    }

    /** Creates an open obligation under the fee head {@code headCode} and posts its CHARGE. Returns the obligation id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID charge(UUID studentId, String headCode, String description, BigDecimal amount, LocalDate dueDate, UUID createdBy) {
        UUID head = jdbc.queryForObject("select id from fee_heads where code = ?", UUID.class, headCode);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into fee_obligations (id, student_id, fee_head_id, description, amount, currency, due_date, status, created_at, updated_at)
                values (?,?,?,?,?,?,?, 'OPEN', now(), now())
                """, id, studentId, head, description, amount, props.currency(), dueDate);
        ledger.post(studentId, "CHARGE", amount, props.currency(), id, null, null, description, createdBy);
        return id;
    }

    /**
     * Cancels a module charge that nothing has been paid against (the CHARGE is reversed, history kept). Returns false
     * when payments or concessions exist — then the charge stays and finance staff handle it as a refund.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancelIfUnpaid(UUID obligationId, String reason, UUID by) {
        Map<String, Object> o = jdbc.queryForList("select * from fee_obligations where id = ? for update", obligationId).stream().findFirst().orElse(null);
        if (o == null || !"OPEN".equals(o.get("status"))) return false;
        if (((BigDecimal) o.get("paid_amount")).signum() != 0 || ((BigDecimal) o.get("concession_amount")).signum() != 0) return false;
        UUID charge = jdbc.queryForObject("select id from ledger_entries where obligation_id = ? and entry_type = 'CHARGE'", UUID.class, obligationId);
        ledger.reverse(charge, "Cancelled: " + reason, by);
        jdbc.update("update fee_obligations set status = 'CANCELLED', updated_at = now(), version = version + 1 where id = ?", obligationId);
        return true;
    }
}
