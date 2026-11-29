package com.college.leave;

import com.college.shared.config.AppProperties;
import com.college.timetable.TeachingSession;
import com.college.timetable.TeachingSessionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Whether a teacher can take a given class: not teaching then, not on (pending or approved) leave covering that
 * half-day, and not in an accepted appointment overlapping the class.
 */
@Component
public class StaffAvailability {

    /** Sessions starting before this local time belong to the first half of the day. */
    public static final LocalTime HALF_DAY_CUTOFF = LocalTime.of(13, 0);

    private final TeachingSessionRepository sessions;
    private final LeaveRequestRepository leaves;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public StaffAvailability(TeachingSessionRepository sessions, LeaveRequestRepository leaves, JdbcTemplate jdbc, AppProperties props) {
        this.sessions = sessions;
        this.leaves = leaves;
        this.jdbc = jdbc;
        this.props = props;
    }

    public String blockingReason(UUID staffId, TeachingSession s) {
        if (sessions.staffBusy(staffId, s.getSessionDate(), s.getSlotId(), s.getId())) return "Teaching another class at that time";
        for (LeaveRequest l : leaves.findActiveForStaffOn(staffId, s.getSessionDate())) {
            if (covers(l, s)) return "On leave";
        }
        Integer appts = jdbc.queryForObject("""
                select count(*) from appointments a join staff st on st.user_id in (a.host_user_id, a.requester_id)
                where st.id = ? and a.status = 'ACCEPTED' and a.start_at < ? and a.end_at > ?
                """, Integer.class, staffId, java.sql.Timestamp.from(s.getEndAt()), java.sql.Timestamp.from(s.getStartAt()));
        if (appts != null && appts > 0) return "Has an appointment at that time";
        return null;
    }

    /** True when the leave (with half-day bounds) includes the session. */
    public boolean covers(LeaveRequest l, TeachingSession s) {
        LocalDate d = s.getSessionDate();
        if (d.isBefore(l.getStartDate()) || d.isAfter(l.getEndDate())) return false;
        boolean firstHalf = s.getStartAt().atZone(props.zone()).toLocalTime().isBefore(HALF_DAY_CUTOFF);
        if (d.equals(l.getStartDate()) && d.equals(l.getEndDate())) {
            return switch (l.getStartHalf()) {
                case "FIRST_HALF" -> firstHalf;
                case "SECOND_HALF" -> !firstHalf;
                default -> true;
            };
        }
        if (d.equals(l.getStartDate()) && "SECOND_HALF".equals(l.getStartHalf()) && firstHalf) return false;
        if (d.equals(l.getEndDate()) && "FIRST_HALF".equals(l.getEndHalf()) && !firstHalf) return false;
        return true;
    }

    public List<TeachingSession> affectedSessions(LeaveRequest l) {
        if (l.getStaffId() == null) return List.of();
        return sessions.findInvolvingStaff(l.getStaffId(), l.getStartDate(), l.getEndDate()).stream()
                .filter(s -> s.getAssignedStaffId().equals(l.getStaffId()) || s.getScheduledStaffId().equals(l.getStaffId()))
                .filter(s -> "SCHEDULED".equals(s.getStatus()) && "NOT_TAKEN".equals(s.getAttendanceStatus()))
                .filter(s -> covers(l, s))
                .toList();
    }
}
