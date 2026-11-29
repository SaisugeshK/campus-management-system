package com.college.admissions;

import com.college.files.FileAccessPolicy;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Document access, dashboard tiles and offer expiry for admissions. */
@Component
public class AdmissionSupport implements FileAccessPolicy, DashboardContributor {

    private static final Logger log = LoggerFactory.getLogger(AdmissionSupport.class);

    private final AdmissionService service;
    private final JdbcTemplate jdbc;

    public AdmissionSupport(AdmissionService service, JdbcTemplate jdbc) {
        this.service = service;
        this.jdbc = jdbc;
    }

    @Override
    public String entityType() {
        return "AdmissionApplication";
    }

    @Override
    public boolean canAttach(AuthContext ctx, UUID entityId) {
        return ctx.has("admissions.review");
    }

    @Override
    public boolean canRead(AuthContext ctx, UUID entityId) {
        return ctx.has("admissions.view");
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        if (!ctx.has("admissions.view")) return;
        Integer review = jdbc.queryForObject("select count(*) from admission_applications where status in ('SUBMITTED','UNDER_REVIEW')", Integer.class);
        Integer toEnroll = jdbc.queryForObject("select count(*) from admission_applications where status = 'OFFER_ACCEPTED'", Integer.class);
        d.tile("admissions-review", "Applications to review", review, toEnroll + " ready to enroll", "/admissions");
    }

    @Scheduled(cron = "0 15 * * * *")
    public void expireOffers() {
        try {
            int n = service.expireOffers();
            if (n > 0) log.info("Expired {} admission offer(s)", n);
        } catch (Exception e) {
            log.warn("Offer expiry failed: {}", e.getMessage());
        }
    }
}
