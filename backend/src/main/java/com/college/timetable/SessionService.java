package com.college.timetable;

import com.college.academics.CourseOffering;
import com.college.academics.CourseOfferingRepository;
import com.college.notifications.NotificationService;
import com.college.organization.OrganizationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.staff.Staff;
import com.college.staff.StaffService;
import com.college.timetable.TimetableDtos.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Session-level schedule changes: listing, cancellation, rescheduling, extra classes and faculty swaps. */
@Service
@Transactional
public class SessionService {

    private final TeachingSessionRepository sessions;
    private final SessionSwapRepository swaps;
    private final TimeSlotRepository slots;
    private final CourseOfferingRepository offerings;
    private final TimetableService timetable;
    private final SessionViews views;
    private final StaffService staffService;
    private final OrganizationService org;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final List<SessionChangeListener> listeners;

    public SessionService(TeachingSessionRepository sessions, SessionSwapRepository swaps, TimeSlotRepository slots,
                          CourseOfferingRepository offerings, TimetableService timetable, SessionViews views,
                          StaffService staffService, OrganizationService org, CurrentUser currentUser,
                          AuditService audit, NotificationService notifications, Lookups lookups, JdbcTemplate jdbc,
                          AppProperties props, List<SessionChangeListener> listeners) {
        this.sessions = sessions;
        this.swaps = swaps;
        this.slots = slots;
        this.offerings = offerings;
        this.timetable = timetable;
        this.views = views;
        this.staffService = staffService;
        this.org = org;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
        this.listeners = listeners;
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public List<SessionView> list(UUID sectionId, UUID staffId, UUID roomId, boolean mine, LocalDate from, LocalDate to) {
        AuthContext ctx = currentUser.get();
        if (to.isBefore(from) || from.plusDays(62).isBefore(to)) throw ApiException.badRequest("invalid_range", "Range must be ascending and at most 62 days");
        if (mine) {
            Optional<Staff> me = staffService.forUser(ctx.userId());
            if (me.isPresent()) return views.of(sessions.findForStaff(me.get().getId(), from, to));
            Optional<UUID> section = jdbc.queryForList("select section_id from students where user_id = ?", UUID.class, ctx.userId())
                    .stream().filter(java.util.Objects::nonNull).findFirst();
            return section.map(s -> views.of(sessions.findForSection(s, from, to))).orElse(List.of());
        }
        if (sectionId != null) {
            if (!ctx.has("timetable.view") && !isOwnSection(ctx, sectionId)) throw ApiException.forbidden("Not allowed");
            return views.of(sessions.findForSection(sectionId, from, to));
        }
        if (staffId != null) {
            Staff s = staffService.get(staffId);
            if (!ctx.isUser(s.getUserId()) && !ctx.hasInDepartment("timetable.view", s.getDepartmentId())) {
                throw ApiException.forbidden("Not allowed");
            }
            return views.of(sessions.findForStaff(staffId, from, to));
        }
        if (roomId != null) {
            currentUser.require("timetable.view");
            return views.of(sessions.findForRoom(roomId, from, to));
        }
        throw ApiException.badRequest("filter_required", "Specify mine, sectionId, staffId or roomId");
    }

    private boolean isOwnSection(AuthContext ctx, UUID sectionId) {
        Integer n = jdbc.queryForObject("select count(*) from students where user_id = ? and section_id = ?", Integer.class, ctx.userId(), sectionId);
        if (n != null && n > 0) return true;
        Integer g = jdbc.queryForObject("""
                select count(*) from guardian_student_links l join guardians g on g.id = l.guardian_id join students s on s.id = l.student_id
                where g.user_id = ? and l.active and s.section_id = ?
                """, Integer.class, ctx.userId(), sectionId);
        return g != null && g > 0;
    }

    @Transactional(readOnly = true)
    public SessionView get(UUID id) {
        currentUser.get();
        return views.of(session(id));
    }

    public TeachingSession session(UUID id) {
        return sessions.findById(id).orElseThrow(() -> ApiException.notFound("Session"));
    }

    // ------------------------------------------------------------------ changes by timetable managers

    public SessionView cancel(UUID id, String reason) {
        TeachingSession s = sessions.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Session"));
        requireManage(s.getSectionId());
        if (!"SCHEDULED".equals(s.getStatus())) throw ApiException.rule("invalid_state", "Only scheduled sessions can be cancelled");
        if (!"NOT_TAKEN".equals(s.getAttendanceStatus())) throw ApiException.rule("attendance_taken", "Attendance already taken for this session");
        s.setStatus("CANCELLED");
        s.setCancelReason(reason);
        sessions.save(s);
        listeners.forEach(l -> l.onCancelled(s));
        notifySession(s, "Class cancelled", reason);
        audit.record("session.cancel", "TeachingSession", id, reason);
        return views.of(s);
    }

    public SessionView reschedule(UUID id, RescheduleRequest req) {
        TeachingSession s = sessions.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Session"));
        requireManage(s.getSectionId());
        if (!"SCHEDULED".equals(s.getStatus()) || !"NOT_TAKEN".equals(s.getAttendanceStatus())) {
            throw ApiException.rule("invalid_state", "Only scheduled sessions without attendance can be rescheduled");
        }
        TeachingSession moved = place(s.getOfferingId(), s.getSectionId(), s.getAssignedStaffId(), s.getScheduledStaffId(), req.date(),
                req.slotId(), req.roomId() != null ? req.roomId() : s.getRoomId(), "RESCHEDULED");
        moved.setRescheduledFrom(s.getId());
        sessions.save(moved);
        s.setStatus("CANCELLED");
        s.setCancelReason("Rescheduled to " + req.date() + ": " + req.reason());
        sessions.save(s);
        listeners.forEach(l -> l.onRescheduled(s, moved));
        notifySession(moved, "Class rescheduled", "Moved from " + s.getSessionDate() + " to " + req.date() + ". " + req.reason());
        audit.record("session.reschedule", "TeachingSession", id, "Moved to " + req.date(), Map.of("newSession", moved.getId()));
        return views.of(moved);
    }

    public SessionView extra(ExtraSessionRequest req) {
        CourseOffering o = offerings.findById(req.offeringId()).orElseThrow(() -> ApiException.notFound("Offering"));
        AuthContext ctx = currentUser.get();
        Optional<Staff> me = staffService.forUser(ctx.userId());
        boolean ownClass = me.isPresent() && me.get().getId().equals(o.getStaffId());
        if (!ownClass && !timetable.canManageSection(ctx, o.getSectionId())) throw ApiException.forbidden("Not allowed");
        TeachingSession s = place(o.getId(), o.getSectionId(), o.getStaffId(), o.getStaffId(), req.date(), req.slotId(), req.roomId(), "EXTRA");
        notifySession(s, "Extra class scheduled", req.date().toString());
        audit.record("session.extra", "TeachingSession", s.getId(), "Extra class on " + req.date());
        return views.of(s);
    }

    /** Places a session after checking holiday, teacher, room and section availability. */
    private TeachingSession place(UUID offeringId, UUID sectionId, UUID assignedStaff, UUID scheduledStaff, LocalDate date, UUID slotId,
                                  UUID roomId, String origin) {
        TimeSlot slot = slots.findById(slotId).orElseThrow(() -> ApiException.notFound("Slot"));
        if (!"CLASS".equals(slot.getSlotType())) throw ApiException.badRequest("not_class_slot", "Not a teaching slot");
        if (date.isBefore(LocalDate.now(props.zone()))) throw ApiException.badRequest("past_date", "Cannot schedule in the past");
        if (org.isHoliday(date) || date.getDayOfWeek() == java.time.DayOfWeek.SUNDAY) throw ApiException.rule("holiday", date + " is not a working day");
        UUID none = new UUID(0, 0);
        if (sessions.staffBusy(assignedStaff, date, slotId, none)) throw ApiException.conflict("teacher_busy", "The teacher has another class then");
        if (sessions.sectionBusy(sectionId, date, slotId, none)) throw ApiException.conflict("section_busy", "The section has another class then");
        if (roomId != null && sessions.roomBusy(roomId, date, slotId, none)) throw ApiException.conflict("room_busy", "The room is occupied then");
        TeachingSession s = new TeachingSession();
        s.setOfferingId(offeringId);
        s.setSectionId(sectionId);
        s.setSessionDate(date);
        s.setSlotId(slotId);
        s.setStartAt(date.atTime(slot.getStartTime()).atZone(props.zone()).toInstant());
        s.setEndAt(date.atTime(slot.getEndTime()).atZone(props.zone()).toInstant());
        s.setRoomId(roomId);
        s.setAssignedStaffId(assignedStaff);
        s.setScheduledStaffId(scheduledStaff);
        s.setOrigin(origin);
        try {
            return sessions.saveAndFlush(s);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw ApiException.conflict("duplicate_session", "This class already meets at that time");
        }
    }

    // ------------------------------------------------------------------ swaps between faculty

    public SwapView requestSwap(SwapRequest req) {
        Staff me = staffService.mine();
        TeachingSession a = session(req.mySessionId());
        TeachingSession b = session(req.otherSessionId());
        if (!a.getAssignedStaffId().equals(me.getId())) throw ApiException.forbidden("You can only offer your own class");
        if (b.getAssignedStaffId().equals(me.getId())) throw ApiException.badRequest("same_teacher", "Pick another teacher's class");
        LocalDate today = LocalDate.now(props.zone());
        for (TeachingSession s : List.of(a, b)) {
            if (!"SCHEDULED".equals(s.getStatus()) || s.getSessionDate().isBefore(today)) {
                throw ApiException.rule("invalid_state", "Both classes must be upcoming and scheduled");
            }
        }
        SessionSwap w = new SessionSwap();
        w.setRequesterStaffId(me.getId());
        w.setSessionAId(a.getId());
        w.setSessionBId(b.getId());
        w.setCounterpartStaffId(b.getAssignedStaffId());
        w.setNote(req.note());
        w.setCreatedAt(Instant.now());
        w = swaps.save(w);
        Staff other = staffService.get(b.getAssignedStaffId());
        if (other.getUserId() != null) {
            notifications.notify(other.getUserId(), "timetable", "Class swap request from " + me.getFullName(),
                    "Swap " + a.getSessionDate() + " with your class on " + b.getSessionDate(), "/timetable/swaps");
        }
        audit.record("swap.request", "SessionSwap", w.getId(), me.getFullName() + " ↔ " + other.getFullName());
        return swapView(w);
    }

    public SwapView respondSwap(UUID swapId, boolean accept) {
        Staff me = staffService.mine();
        SessionSwap w = swaps.findById(swapId).orElseThrow(() -> ApiException.notFound("Swap"));
        if (!w.getCounterpartStaffId().equals(me.getId())) throw ApiException.forbidden("Only the other teacher can respond");
        if (!"PENDING".equals(w.getStatus())) throw ApiException.rule("invalid_state", "Swap already " + w.getStatus().toLowerCase());
        TeachingSession a = sessions.findForUpdate(w.getSessionAId()).orElseThrow();
        TeachingSession b = sessions.findForUpdate(w.getSessionBId()).orElseThrow();
        if (accept) {
            if (!a.getAssignedStaffId().equals(w.getRequesterStaffId()) || !b.getAssignedStaffId().equals(w.getCounterpartStaffId())
                    || !"SCHEDULED".equals(a.getStatus()) || !"SCHEDULED".equals(b.getStatus())) {
                throw ApiException.rule("stale_swap", "One of the classes changed; the swap is no longer valid");
            }
            if (sessions.staffBusy(w.getRequesterStaffId(), b.getSessionDate(), b.getSlotId(), b.getId())) {
                throw ApiException.conflict("teacher_busy", "The requester is busy at your class time");
            }
            if (sessions.staffBusy(w.getCounterpartStaffId(), a.getSessionDate(), a.getSlotId(), a.getId())) {
                throw ApiException.conflict("teacher_busy", "You are busy at the requester's class time");
            }
            a.setAssignedStaffId(w.getCounterpartStaffId());
            b.setAssignedStaffId(w.getRequesterStaffId());
            sessions.save(a);
            sessions.save(b);
        }
        w.setStatus(accept ? "ACCEPTED" : "DECLINED");
        w.setRespondedAt(Instant.now());
        swaps.save(w);
        Staff requester = staffService.get(w.getRequesterStaffId());
        if (requester.getUserId() != null) {
            notifications.notify(requester.getUserId(), "timetable", "Swap " + (accept ? "accepted" : "declined") + " by " + me.getFullName(),
                    null, "/timetable/swaps");
        }
        audit.record(accept ? "swap.accept" : "swap.decline", "SessionSwap", swapId, me.getFullName());
        return swapView(w);
    }

    public SwapView cancelSwap(UUID swapId) {
        Staff me = staffService.mine();
        SessionSwap w = swaps.findById(swapId).orElseThrow(() -> ApiException.notFound("Swap"));
        if (!w.getRequesterStaffId().equals(me.getId())) throw ApiException.forbidden("Only the requester can cancel");
        if (!"PENDING".equals(w.getStatus())) throw ApiException.rule("invalid_state", "Swap already " + w.getStatus().toLowerCase());
        w.setStatus("CANCELLED");
        swaps.save(w);
        return swapView(w);
    }

    @Transactional(readOnly = true)
    public List<SwapView> mySwaps() {
        Staff me = staffService.mine();
        return swaps.findByRequesterStaffIdOrCounterpartStaffIdOrderByCreatedAtDesc(me.getId(), me.getId()).stream().map(this::swapView).toList();
    }

    private SwapView swapView(SessionSwap w) {
        Map<UUID, String> names = lookups.staff(List.of(w.getRequesterStaffId(), w.getCounterpartStaffId()));
        return new SwapView(w.getId(), w.getRequesterStaffId(), names.get(w.getRequesterStaffId()), w.getCounterpartStaffId(),
                names.get(w.getCounterpartStaffId()), views.of(session(w.getSessionAId())), views.of(session(w.getSessionBId())),
                w.getStatus(), w.getNote(), w.getCreatedAt());
    }

    // ------------------------------------------------------------------ helpers

    private void requireManage(UUID sectionId) {
        if (!timetable.canManageSection(currentUser.get(), sectionId)) throw ApiException.forbidden("Only the department's timetable managers can change this");
    }

    /** Notifies the assigned teacher and the section's students. */
    public void notifySession(TeachingSession s, String title, String body) {
        String label = lookups.offerings(List.of(s.getOfferingId())).get(s.getOfferingId());
        String text = label + " · " + s.getSessionDate() + (body == null ? "" : " — " + body);
        Staff t = staffService.get(s.getAssignedStaffId());
        if (t.getUserId() != null) notifications.notify(t.getUserId(), "timetable", title, text, "/timetable");
        List<UUID> studentUsers = jdbc.queryForList("select user_id from students where section_id = ? and status = 'ACTIVE' and user_id is not null",
                UUID.class, s.getSectionId());
        notifications.notifyAll(studentUsers, "timetable", title, text, "/timetable");
    }
}
