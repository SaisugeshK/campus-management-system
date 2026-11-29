package com.college.leave;

import com.college.academics.CourseOffering;
import com.college.academics.CourseOfferingRepository;
import com.college.leave.LeaveDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.staff.Staff;
import com.college.staff.StaffRepository;
import com.college.timetable.SessionChangeListener;
import com.college.timetable.TeachingSession;
import com.college.timetable.TeachingSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Substitute coverage for classes affected by leave (PLAN.md 6.4): recommend available eligible faculty, offer,
 * acknowledge or decline, expire, release, and report uncovered classes. A substitute gains attendance access only
 * for the specific session they accepted (the session's assigned teacher).
 */
@Service
@Transactional
public class CoverageService implements SessionChangeListener {

    static final Set<String> LIVE = Set.of("UNCOVERED", "OFFERED", "ACCEPTED", "DELIVERED");

    private final CoverageAssignmentRepository assignments;
    private final CoverageEventRepository events;
    private final LeaveRequestRepository leaves;
    private final TeachingSessionRepository sessions;
    private final CourseOfferingRepository offerings;
    private final StaffRepository staff;
    private final StaffAvailability availability;
    private final PolicyService policy;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final AppProperties props;

    public CoverageService(CoverageAssignmentRepository assignments, CoverageEventRepository events, LeaveRequestRepository leaves,
                           TeachingSessionRepository sessions, CourseOfferingRepository offerings, StaffRepository staff,
                           StaffAvailability availability, PolicyService policy, CurrentUser currentUser, AuditService audit,
                           NotificationService notifications, Lookups lookups, AppProperties props) {
        this.assignments = assignments;
        this.events = events;
        this.leaves = leaves;
        this.sessions = sessions;
        this.offerings = offerings;
        this.staff = staff;
        this.availability = availability;
        this.policy = policy;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.props = props;
    }

    boolean requireCoverageForElective() {
        return policy.getBool("leave.require_coverage_elective", true);
    }

    // ------------------------------------------------------------------ lifecycle driven by leave

    void createForLeave(LeaveRequest l) {
        for (TeachingSession s : availability.affectedSessions(l)) {
            if (assignments.findLiveForSession(s.getId()).isPresent()) continue;
            CoverageAssignment c = new CoverageAssignment();
            c.setLeaveRequestId(l.getId());
            c.setSessionId(s.getId());
            c.setOriginalStaffId(l.getStaffId());
            c.setHandoverNotes(l.getHandoverNotes());
            c = assignments.save(c);
            event(c, "CREATED", null, "Affected by leave");
        }
        refreshLeaveStatus(l);
    }

    /** Leave dates changed: release rows no longer affected and add rows for newly affected classes (history kept). */
    void reevaluate(LeaveRequest l) {
        Set<UUID> affected = new HashSet<>();
        availability.affectedSessions(l).forEach(s -> affected.add(s.getId()));
        for (CoverageAssignment c : assignments.findByLeaveRequestIdOrderByCreatedAtAsc(l.getId())) {
            if (LIVE.contains(c.getStatus()) && !affected.contains(c.getSessionId())) release(c, "No longer affected after leave change");
        }
        createForLeave(l);
    }

    void releaseForLeave(LeaveRequest l, String reason) {
        for (CoverageAssignment c : assignments.findByLeaveRequestIdOrderByCreatedAtAsc(l.getId())) {
            if (List.of("UNCOVERED", "OFFERED", "ACCEPTED").contains(c.getStatus())) release(c, reason);
        }
        l.setCoverageStatus("NOT_REQUIRED");
        leaves.save(l);
    }

    private void release(CoverageAssignment c, String reason) {
        TeachingSession s = sessions.findForUpdate(c.getSessionId()).orElseThrow();
        if ("ACCEPTED".equals(c.getStatus()) && "NOT_TAKEN".equals(s.getAttendanceStatus())) {
            s.setAssignedStaffId(c.getOriginalStaffId());
            sessions.save(s);
        }
        if (c.getSubstituteStaffId() != null && List.of("OFFERED", "ACCEPTED").contains(c.getStatus())) {
            notifyStaff(c.getSubstituteStaffId(), "Substitution no longer needed", label(s) + " — " + reason);
        }
        c.setStatus("RELEASED");
        assignments.save(c);
        event(c, "RELEASED", c.getSubstituteStaffId(), reason);
    }

    void updateHandover(LeaveRequest l, String notes) {
        for (CoverageAssignment c : assignments.findByLeaveRequestIdOrderByCreatedAtAsc(l.getId())) {
            if (LIVE.contains(c.getStatus())) {
                c.setHandoverNotes(notes);
                assignments.save(c);
            }
        }
    }

    // ------------------------------------------------------------------ planning by HOD

    @Transactional(readOnly = true)
    public List<Candidate> recommendations(UUID assignmentId, boolean includeOtherDepartments) {
        CoverageAssignment c = get(assignmentId);
        TeachingSession s = sessions.findById(c.getSessionId()).orElseThrow();
        Staff original = staff.findById(c.getOriginalStaffId()).orElseThrow();
        requirePlanner(original.getDepartmentId());
        CourseOffering o = offerings.findById(s.getOfferingId()).orElseThrow();
        List<Staff> pool = includeOtherDepartments ? staff.findActiveTeaching() : staff.findActiveTeachingInDepartment(original.getDepartmentId());
        int maxPerDay = policy.getInt("coverage.max_daily_sessions", 6);
        Map<UUID, String> depts = lookups.departments(pool.stream().map(Staff::getDepartmentId).toList());
        List<Candidate> out = new ArrayList<>();
        for (Staff p : pool) {
            if (p.getId().equals(original.getId())) continue;
            if (availability.blockingReason(p.getId(), s) != null) continue;
            long load = sessions.countForStaffOnDate(p.getId(), s.getSessionDate());
            if (load >= maxPerDay) continue;
            boolean sameDept = p.getDepartmentId().equals(original.getDepartmentId());
            boolean subject = offerings.hasTaught(p.getId(), o.getSubjectId());
            boolean eligible = sameDept || subject;
            out.add(new Candidate(p.getId(), p.getFullName(), depts.get(p.getDepartmentId()), sameDept, subject, eligible, load,
                    eligible ? (subject ? "Has taught this subject" : "Same department") : "Outside department — needs override"));
        }
        out.sort(Comparator.comparing(Candidate::eligible).reversed().thenComparing(Candidate::subjectMatch, Comparator.reverseOrder())
                .thenComparingLong(Candidate::sessionsThatDay).thenComparing(Candidate::name));
        return out;
    }

    public CoverageView offer(UUID assignmentId, OfferRequest req) {
        CoverageAssignment c = lock(assignmentId);
        Staff original = staff.findById(c.getOriginalStaffId()).orElseThrow();
        AuthContext ctx = requirePlanner(original.getDepartmentId());
        if (!"UNCOVERED".equals(c.getStatus())) throw ApiException.rule("invalid_state", "Only uncovered classes can be offered");
        TeachingSession s = sessions.findById(c.getSessionId()).orElseThrow();
        if (s.getSessionDate().isBefore(LocalDate.now(props.zone()))) throw ApiException.rule("past_session", "This class is in the past");
        Staff sub = staff.findById(req.substituteStaffId()).orElseThrow(() -> ApiException.notFound("Staff member"));
        if (sub.getId().equals(original.getId())) throw ApiException.badRequest("same_teacher", "Pick a different teacher");
        if (!"TEACHING".equals(sub.getStaffType()) || !"ACTIVE".equals(sub.getStatus())) throw ApiException.rule("not_eligible", "Substitute must be active teaching staff");
        String blocked = availability.blockingReason(sub.getId(), s);
        if (blocked != null) throw ApiException.conflict("substitute_unavailable", sub.getFullName() + ": " + blocked);
        if (sessions.countForStaffOnDate(sub.getId(), s.getSessionDate()) >= policy.getInt("coverage.max_daily_sessions", 6)) {
            throw ApiException.rule("workload_exceeded", sub.getFullName() + " already has the maximum classes that day");
        }
        CourseOffering o = offerings.findById(s.getOfferingId()).orElseThrow();
        boolean eligible = sub.getDepartmentId().equals(original.getDepartmentId()) || offerings.hasTaught(sub.getId(), o.getSubjectId());
        if (!eligible) {
            if (!ctx.hasInDepartment("coverage.override", original.getDepartmentId())) {
                throw ApiException.forbidden("Assigning a teacher outside the eligible pool needs override permission");
            }
            if (req.overrideReason() == null || req.overrideReason().isBlank()) {
                throw ApiException.badRequest("reason_required", "Give a reason for overriding subject eligibility");
            }
            c.setOverrideReason(req.overrideReason());
        }
        int hours = policy.getInt("coverage.offer_expiry_hours", 12);
        Instant expiry = Instant.now().plus(Duration.ofHours(hours));
        if (expiry.isAfter(s.getStartAt())) expiry = s.getStartAt();
        c.setSubstituteStaffId(sub.getId());
        c.setStatus("OFFERED");
        c.setOfferedAt(Instant.now());
        c.setOfferExpiresAt(expiry);
        c.setOfferedBy(ctx.userId());
        if (req.handoverNotes() != null) c.setHandoverNotes(req.handoverNotes());
        assignments.save(c);
        event(c, "OFFERED", sub.getId(), c.getOverrideReason() == null ? null : "Override: " + c.getOverrideReason());
        notifyStaff(sub.getId(), "Substitution request", label(s) + " — please accept or decline");
        audit.record("coverage.offer", "CoverageAssignment", c.getId(), sub.getFullName());
        refreshLeaveStatus(c);
        return view(c);
    }

    /** The substitute acknowledges. Availability is re-checked under row locks to avoid double-booking. */
    public CoverageView respond(UUID assignmentId, boolean accept, String note) {
        CoverageAssignment c = lock(assignmentId);
        Staff me = staff.findByUserId(currentUser.id()).orElseThrow(() -> ApiException.forbidden("Not a staff member"));
        if (!me.getId().equals(c.getSubstituteStaffId())) throw ApiException.forbidden("This offer is for another teacher");
        if (!"OFFERED".equals(c.getStatus())) throw ApiException.rule("invalid_state", "This offer is no longer open");
        if (c.getOfferExpiresAt() != null && Instant.now().isAfter(c.getOfferExpiresAt())) {
            expire(c);
            throw ApiException.rule("offer_expired", "This offer has expired");
        }
        TeachingSession s = sessions.findForUpdate(c.getSessionId()).orElseThrow();
        c.setRespondedAt(Instant.now());
        if (accept) {
            staff.findForUpdate(me.getId());
            String blocked = availability.blockingReason(me.getId(), s);
            if (blocked != null) throw ApiException.conflict("substitute_unavailable", blocked);
            s.setAssignedStaffId(me.getId());
            sessions.save(s);
            c.setStatus("ACCEPTED");
            assignments.save(c);
            event(c, "ACCEPTED", me.getId(), note);
            notifyStaff(c.getOriginalStaffId(), "Substitute confirmed", me.getFullName() + " will take " + label(s));
        } else {
            c.setStatus("UNCOVERED");
            UUID declined = c.getSubstituteStaffId();
            c.setSubstituteStaffId(null);
            c.setOfferExpiresAt(null);
            assignments.save(c);
            event(c, "DECLINED", declined, note);
            if (c.getOfferedBy() != null) {
                notifications.notify(c.getOfferedBy(), "coverage", "Substitution declined", me.getFullName() + " declined " + label(s)
                        + (note == null ? "" : ": " + note), "/coverage");
            }
        }
        audit.record(accept ? "coverage.accept" : "coverage.decline", "CoverageAssignment", c.getId(), me.getFullName());
        refreshLeaveStatus(c);
        return view(c);
    }

    /** Expires unanswered offers; the class returns to uncovered (scheduled job). */
    public int expireOffers() {
        int n = 0;
        for (CoverageAssignment c : assignments.findExpiredOffers(Instant.now())) {
            expire(lock(c.getId()));
            n++;
        }
        return n;
    }

    private void expire(CoverageAssignment c) {
        UUID sub = c.getSubstituteStaffId();
        c.setStatus("UNCOVERED");
        c.setSubstituteStaffId(null);
        c.setOfferExpiresAt(null);
        assignments.save(c);
        event(c, "EXPIRED", sub, "Offer not answered in time");
        if (c.getOfferedBy() != null) {
            notifications.notify(c.getOfferedBy(), "coverage", "Substitution offer expired", "The class is uncovered again", "/coverage");
        }
        refreshLeaveStatus(c);
    }

    /** Substitute delivered the class (attendance submitted). */
    public void markDelivered(UUID sessionId) {
        assignments.findLiveForSession(sessionId).filter(c -> "ACCEPTED".equals(c.getStatus())).ifPresent(c -> {
            c.setStatus("DELIVERED");
            assignments.save(c);
            event(c, "DELIVERED", c.getSubstituteStaffId(), null);
        });
    }

    @Override
    public void onCancelled(TeachingSession session) {
        assignments.findLiveForSession(session.getId()).ifPresent(c -> {
            if (c.getSubstituteStaffId() != null) notifyStaff(c.getSubstituteStaffId(), "Class cancelled", label(session));
            c.setStatus("CLASS_CANCELLED");
            assignments.save(c);
            event(c, "CANCELLED_CLASS", c.getSubstituteStaffId(), session.getCancelReason());
            refreshLeaveStatus(c);
        });
    }

    @Override
    public void onRescheduled(TeachingSession original, TeachingSession replacement) {
        onCancelled(original);
        // The moved class needs coverage again if its teacher is still on leave at the new time.
        for (LeaveRequest l : leaves.findActiveForStaffOn(replacement.getScheduledStaffId(), replacement.getSessionDate())) {
            if (availability.covers(l, replacement)) createForLeave(l);
        }
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public List<CoverageView> viewsForLeave(UUID leaveId) {
        return assignments.findByLeaveRequestIdOrderByCreatedAtAsc(leaveId).stream().map(this::view)
                .sorted(Comparator.comparing(CoverageView::sessionDate)).toList();
    }

    /** Offers and accepted substitutions of the current teacher. */
    @Transactional(readOnly = true)
    public List<CoverageView> mySubstitutions() {
        Staff me = staff.findByUserId(currentUser.id()).orElseThrow(() -> ApiException.rule("not_staff", "Requires a staff record"));
        return assignments.findBySubstituteStaffIdAndStatusIn(me.getId(), List.of("OFFERED", "ACCEPTED", "DELIVERED")).stream()
                .map(this::view).sorted(Comparator.comparing(CoverageView::sessionDate).reversed()).toList();
    }

    /** Uncovered-class report for the planner's departments. */
    @Transactional(readOnly = true)
    public List<CoverageView> openCoverage(LocalDate from, LocalDate to) {
        AuthContext ctx = currentUser.require("coverage.manage");
        Set<UUID> scope = ctx.departmentScope("coverage.manage");
        LocalDate f = from == null ? LocalDate.now(props.zone()) : from;
        LocalDate t = to == null ? f.plusDays(14) : to;
        List<CoverageView> out = new ArrayList<>();
        for (CoverageAssignment c : assignments.findByStatusIn(List.of("UNCOVERED", "OFFERED", "ACCEPTED"))) {
            Staff original = staff.findById(c.getOriginalStaffId()).orElseThrow();
            if (scope != null && !scope.contains(original.getDepartmentId())) continue;
            CoverageView v = view(c);
            if (v.sessionDate().isBefore(f) || v.sessionDate().isAfter(t)) continue;
            out.add(v);
        }
        out.sort(Comparator.comparing(CoverageView::sessionDate).thenComparing(CoverageView::slotName, Comparator.nullsLast(String::compareTo)));
        return out;
    }

    @Transactional(readOnly = true)
    public List<CoverageEventView> history(UUID assignmentId) {
        CoverageAssignment c = get(assignmentId);
        AuthContext ctx = currentUser.get();
        Staff original = staff.findById(c.getOriginalStaffId()).orElseThrow();
        boolean involved = ctx.isUser(original.getUserId())
                || (c.getSubstituteStaffId() != null && staff.findById(c.getSubstituteStaffId()).map(s -> ctx.isUser(s.getUserId())).orElse(false))
                || ctx.hasInDepartment("coverage.manage", original.getDepartmentId());
        if (!involved) throw ApiException.forbidden("Not allowed");
        List<CoverageEvent> list = events.findByAssignmentIdOrderByCreatedAtAsc(assignmentId);
        Map<UUID, String> users = lookups.users(list.stream().map(CoverageEvent::getActorId).toList());
        Map<UUID, String> staffNames = lookups.staff(list.stream().map(CoverageEvent::getStaffId).toList());
        return list.stream().map(e -> new CoverageEventView(e.getAction(), e.getActorId() == null ? "System" : users.get(e.getActorId()),
                staffNames.get(e.getStaffId()), e.getNote(), e.getCreatedAt())).toList();
    }

    // ------------------------------------------------------------------ helpers

    private AuthContext requirePlanner(UUID departmentId) {
        AuthContext ctx = currentUser.get();
        if (!ctx.hasInDepartment("coverage.manage", departmentId)) throw ApiException.forbidden("Only the department can plan coverage");
        return ctx;
    }

    private void refreshLeaveStatus(CoverageAssignment c) {
        if (c.getLeaveRequestId() != null) leaves.findById(c.getLeaveRequestId()).ifPresent(this::refreshLeaveStatus);
    }

    void refreshLeaveStatus(LeaveRequest l) {
        List<CoverageAssignment> live = assignments.findByLeaveRequestIdOrderByCreatedAtAsc(l.getId()).stream()
                .filter(x -> LIVE.contains(x.getStatus())).toList();
        String status;
        if (live.isEmpty()) status = "NOT_REQUIRED";
        else {
            long covered = live.stream().filter(x -> List.of("ACCEPTED", "DELIVERED").contains(x.getStatus())).count();
            status = covered == live.size() ? "COVERED" : covered == 0 ? "UNCOVERED" : "PARTIAL";
        }
        if (!status.equals(l.getCoverageStatus())) {
            l.setCoverageStatus(status);
            leaves.save(l);
        }
    }

    private CoverageAssignment get(UUID id) {
        return assignments.findById(id).orElseThrow(() -> ApiException.notFound("Coverage"));
    }

    private CoverageAssignment lock(UUID id) {
        return assignments.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Coverage"));
    }

    private void event(CoverageAssignment c, String action, UUID staffId, String note) {
        CoverageEvent e = new CoverageEvent();
        e.setAssignmentId(c.getId());
        e.setAction(action);
        e.setActorId(currentUser.findId().orElse(null));
        e.setStaffId(staffId);
        e.setNote(note);
        events.save(e);
    }

    private void notifyStaff(UUID staffId, String title, String body) {
        staff.findById(staffId).map(Staff::getUserId).ifPresent(u -> notifications.notify(u, "coverage", title, body, "/substitutions"));
    }

    private String label(TeachingSession s) {
        return lookups.offerings(List.of(s.getOfferingId())).get(s.getOfferingId()) + " on " + s.getSessionDate() + " "
                + lookups.slots(List.of(s.getSlotId())).get(s.getSlotId());
    }

    CoverageView view(CoverageAssignment c) {
        TeachingSession s = sessions.findById(c.getSessionId()).orElseThrow();
        Map<UUID, String> names = lookups.staff(java.util.Arrays.asList(c.getOriginalStaffId(), c.getSubstituteStaffId()));
        return new CoverageView(c.getId(), s.getId(), s.getSessionDate(), lookups.slots(List.of(s.getSlotId())).get(s.getSlotId()),
                lookups.subjects(List.of(offerings.findById(s.getOfferingId()).orElseThrow().getSubjectId())).values().stream().findFirst().orElse(null),
                lookups.sections(List.of(s.getSectionId())).get(s.getSectionId()), c.getOriginalStaffId(), names.get(c.getOriginalStaffId()),
                c.getSubstituteStaffId(), names.get(c.getSubstituteStaffId()), c.getStatus(), c.getOfferExpiresAt(), c.getOverrideReason(),
                c.getHandoverNotes(), s.getStatus(), s.getAttendanceStatus(), c.getLeaveRequestId());
    }
}
