package com.college.attendance;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Correction approvals, lock job and dashboard tiles for attendance. */
@Component
public class AttendanceSupport implements ApprovalEffectHandler, DashboardContributor {

    private static final Logger log = LoggerFactory.getLogger(AttendanceSupport.class);

    private final AttendanceService attendance;
    private final JdbcTemplate jdbc;

    public AttendanceSupport(@Lazy AttendanceService attendance, JdbcTemplate jdbc) {
        this.attendance = attendance;
        this.jdbc = jdbc;
    }

    @Override
    public String requestType() {
        return "ATTENDANCE_CORRECTION";
    }

    @Override
    public void onApproved(ApprovalRequest request) {
        attendance.applyCorrection(request, true);
    }

    @Override
    public void onRejected(ApprovalRequest request) {
        attendance.applyCorrection(request, false);
    }

    @Override
    public void onCancelled(ApprovalRequest request) {
        attendance.applyCorrection(request, false);
    }

    @Scheduled(fixedDelay = 600_000, initialDelay = 45_000)
    public void lockJob() {
        try {
            int n = attendance.lockExpired();
            if (n > 0) log.info("Locked attendance for {} session(s)", n);
        } catch (Exception e) {
            log.warn("Attendance lock job failed: {}", e.getMessage());
        }
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        jdbc.query("select id from staff where user_id = ?", rs -> {
            UUID staffId = (UUID) rs.getObject(1);
            Integer today = jdbc.queryForObject("select count(*) from teaching_sessions where assigned_staff_id = ? and session_date = current_date and status <> 'CANCELLED'",
                    Integer.class, staffId);
            Integer pending = jdbc.queryForObject("""
                    select count(*) from teaching_sessions where assigned_staff_id = ? and session_date between current_date - 3 and current_date
                      and status <> 'CANCELLED' and attendance_status = 'NOT_TAKEN' and start_at < now()
                    """, Integer.class, staffId);
            d.alertTile("classes-today", "Classes today", today, pending + " awaiting attendance", "/attendance", pending != null && pending > 0);
        }, ctx.userId());
        jdbc.query("select id from students where user_id = ?", rs -> {
            d.tile("my-attendance", "My attendance", "View", "Subject-wise percentages", "/attendance/me");
        }, ctx.userId());
    }
}
