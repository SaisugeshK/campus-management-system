package com.college.finance;

import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** Payment-attempt expiry and finance dashboard tiles. */
@Component
public class FinanceJobs implements DashboardContributor {

    private static final Logger log = LoggerFactory.getLogger(FinanceJobs.class);

    private final PaymentService payments;
    private final FinanceStatus status;
    private final JdbcTemplate jdbc;

    public FinanceJobs(PaymentService payments, FinanceStatus status, JdbcTemplate jdbc) {
        this.payments = payments;
        this.status = status;
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    public void expire() {
        try {
            int n = payments.expireStale();
            if (n > 0) log.info("Expired {} unfinished payment attempt(s)", n);
        } catch (Exception e) {
            log.warn("Payment expiry failed: {}", e.getMessage());
        }
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().ifPresent(sid -> {
            BigDecimal outstanding = status.outstanding(sid);
            BigDecimal overdue = status.overdueAmount(sid);
            d.alertTile("my-fees", "Fees outstanding", outstanding.toPlainString(),
                    overdue.signum() > 0 ? overdue.toPlainString() + " overdue" : null, "/fees/me", overdue.signum() > 0);
        });
        if (ctx.has("fees.manage")) {
            Map<String, Object> today = jdbc.queryForMap("""
                    select count(*) n, coalesce(sum(amount), 0) total from payments where status = 'SUCCEEDED' and completed_at >= current_date
                    """);
            BigDecimal overdue = jdbc.queryForObject("""
                    select coalesce(sum(amount - paid_amount - concession_amount), 0) from fee_obligations
                    where status in ('OPEN','PARTIAL') and due_date < current_date
                    """, BigDecimal.class);
            d.tile("collections-today", "Collected today", ((BigDecimal) today.get("total")).toPlainString(),
                    today.get("n") + " payment(s)", "/payments");
            d.alertTile("fees-overdue", "Overdue fees", overdue == null ? "0" : overdue.toPlainString(), null, "/fees",
                    overdue != null && overdue.signum() > 0);
        }
    }
}
