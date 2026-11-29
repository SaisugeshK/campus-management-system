package com.college.appointments;

import com.college.files.FileAccessPolicy;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Reservation expiry, dashboard tiles and attachment access for appointments. */
@Component
public class AppointmentJobs implements DashboardContributor, FileAccessPolicy {

    private static final Logger log = LoggerFactory.getLogger(AppointmentJobs.class);

    private final AppointmentService service;
    private final JdbcTemplate jdbc;

    public AppointmentJobs(AppointmentService service, JdbcTemplate jdbc) {
        this.service = service;
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelay = 120_000, initialDelay = 20_000)
    public void expireReservations() {
        try {
            int n = service.expireStale();
            if (n > 0) log.info("Expired {} appointment reservation(s)", n);
        } catch (Exception e) {
            log.warn("Appointment expiry failed: {}", e.getMessage());
        }
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        UUID me = ctx.userId();
        // Requests waiting on calendars this user manages (own or delegated).
        Integer pending = jdbc.queryForObject("""
                select count(*) from appointments a
                where a.status in ('PENDING','RESCHEDULE_PROPOSED') and a.reservation_expires_at is distinct from null
                  and a.reservation_expires_at > now()
                  and (a.host_user_id = ? or a.host_user_id in (select delegator_id from delegations where delegate_id = ?
                       and scope = 'APPOINTMENTS' and revoked_at is null and valid_from <= now() and valid_to > now()))
                """, Integer.class, me, me);
        Integer proposals = jdbc.queryForObject("""
                select count(*) from appointments a where a.status = 'RESCHEDULE_PROPOSED' and a.requester_id = ?
                  and a.proposed_by <> ?
                """, Integer.class, me, me);
        if (ctx.has("appointments.host") || (pending != null && pending > 0)) {
            d.alertTile("appointment_requests", "Appointment requests", pending, null, "/appointments/calendar",
                    pending != null && pending > 0);
        }
        if (proposals != null && proposals > 0) {
            d.alertTile("appointment_proposals", "New times to confirm", proposals, null, "/appointments", true);
        }
        List<Dashboard.ListItem> upcoming = new ArrayList<>();
        jdbc.query("""
                select a.id, a.title, u.display_name, a.start_at from appointments a join users u on u.id = a.host_user_id
                where a.status = 'ACCEPTED' and a.start_at >= now() and a.start_at < now() + interval '7 days'
                  and (a.host_user_id = ? or a.requester_id = ?
                       or exists (select 1 from appointment_participants p where p.appointment_id = a.id and p.user_id = ?))
                order by a.start_at limit 5
                """, rs -> {
            upcoming.add(new Dashboard.ListItem(rs.getString(2), "with " + rs.getString(3),
                    "/appointments/" + rs.getObject(1), ((Timestamp) rs.getTimestamp(4)).toInstant()));
        }, me, me, me);
        if (!upcoming.isEmpty()) d.panel("upcoming_meetings", "Upcoming meetings", upcoming, "/appointments");
    }

    @Override
    public String entityType() {
        return AppointmentService.SUBJECT;
    }

    @Override
    public boolean canAttach(AuthContext ctx, UUID entityId) {
        return service.canAttach(ctx, entityId);
    }

    @Override
    public boolean canRead(AuthContext ctx, UUID entityId) {
        return service.canSee(ctx, entityId);
    }
}
