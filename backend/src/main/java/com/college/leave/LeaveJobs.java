package com.college.leave;

import com.college.files.FileAccessPolicy;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import com.college.staff.StaffRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Offer expiry, dashboard tiles and handover document access for leave/coverage. */
@Component
public class LeaveJobs implements DashboardContributor, FileAccessPolicy {

    private static final Logger log = LoggerFactory.getLogger(LeaveJobs.class);

    private final CoverageService coverage;
    private final LeaveRequestRepository leaves;
    private final StaffRepository staff;
    private final JdbcTemplate jdbc;

    public LeaveJobs(CoverageService coverage, LeaveRequestRepository leaves, StaffRepository staff, JdbcTemplate jdbc) {
        this.coverage = coverage;
        this.leaves = leaves;
        this.staff = staff;
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 30_000)
    public void expireOffers() {
        try {
            int n = coverage.expireOffers();
            if (n > 0) log.info("Expired {} substitution offer(s)", n);
        } catch (Exception e) {
            log.warn("Coverage expiry failed: {}", e.getMessage());
        }
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        jdbc.query("select id from staff where user_id = ?", rs -> {
            UUID staffId = (UUID) rs.getObject(1);
            Integer offers = jdbc.queryForObject("select count(*) from coverage_assignments where substitute_staff_id = ? and status = 'OFFERED'",
                    Integer.class, staffId);
            Integer upcoming = jdbc.queryForObject("""
                    select count(*) from coverage_assignments c join teaching_sessions s on s.id = c.session_id
                    where c.substitute_staff_id = ? and c.status = 'ACCEPTED' and s.session_date >= current_date
                    """, Integer.class, staffId);
            d.alertTile("substitutions", "Substitution requests", offers, upcoming + " upcoming substitution(s)", "/substitutions",
                    offers != null && offers > 0);
        }, ctx.userId());
        if (ctx.has("coverage.manage")) {
            var scope = ctx.departmentScope("coverage.manage");
            Integer uncovered = jdbc.queryForObject("""
                    select count(*) from coverage_assignments c join teaching_sessions s on s.id = c.session_id
                    join staff st on st.id = c.original_staff_id
                    where c.status in ('UNCOVERED','OFFERED') and s.session_date between current_date and current_date + 7
                    """ + (scope == null ? "" : " and st.department_id = any(?)"), Integer.class,
                    scope == null ? new Object[0] : new Object[]{scope.toArray(new UUID[0])});
            d.alertTile("uncovered", "Uncovered classes (7 days)", uncovered, null, "/coverage", uncovered != null && uncovered > 0);
        }
    }

    @Override
    public String entityType() {
        return "LeaveRequest";
    }

    @Override
    public boolean canAttach(AuthContext ctx, UUID entityId) {
        return leaves.findById(entityId).map(l -> l.getUserId().equals(ctx.userId())
                && java.util.List.of("PENDING", "RETURNED", "APPROVED").contains(l.getStatus())).orElse(false);
    }

    @Override
    public boolean canRead(AuthContext ctx, UUID entityId) {
        return leaves.findById(entityId).map(l -> {
            if (l.getUserId().equals(ctx.userId())) return true;
            if (l.getDepartmentId() != null && (ctx.hasInDepartment("leave.approve", l.getDepartmentId())
                    || ctx.hasInDepartment("coverage.manage", l.getDepartmentId()))) return true;
            if (ctx.hasCollegeWide("leave.manage")) return true;
            // substitutes may read handover material for leave they cover
            return staff.findByUserId(ctx.userId()).map(me -> jdbc.queryForObject(
                    "select count(*) from coverage_assignments where leave_request_id = ? and substitute_staff_id = ? and status in ('OFFERED','ACCEPTED','DELIVERED')",
                    Integer.class, entityId, me.getId()) > 0).orElse(false);
        }).orElse(false);
    }
}
