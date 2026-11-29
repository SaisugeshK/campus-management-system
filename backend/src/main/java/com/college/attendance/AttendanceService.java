package com.college.attendance;

import com.college.academics.CourseOffering;
import com.college.academics.CourseOfferingRepository;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.attendance.AttendanceDtos.*;
import com.college.leave.CoverageService;
import com.college.leave.LeaveRequest;
import com.college.leave.LeaveRequestRepository;
import com.college.notifications.NotificationService;
import com.college.organization.OrganizationService;
import com.college.organization.Term;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.staff.Staff;
import com.college.staff.StaffService;
import com.college.students.RosterService;
import com.college.students.Student;
import com.college.students.StudentAccess;
import com.college.students.StudentDtos.RosterEntry;
import com.college.students.StudentRepository;
import com.college.timetable.SessionViews;
import com.college.timetable.TeachingSession;
import com.college.timetable.TeachingSessionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Subject/session attendance (PLAN.md 6.5). Only the session's assigned teacher (including a substitute for that
 * session) can mark. Submitted attendance locks after a policy window; later changes need an approved correction.
 * Percentages exclude cancelled sessions and optionally excused absences.
 */
@Service
@Transactional
public class AttendanceService {

    static final Set<String> PRESENTISH = Set.of("PRESENT", "LATE");
    private static final Duration EARLY_MARKING = Duration.ofMinutes(15);

    private final TeachingSessionRepository sessions;
    private final AttendanceRecordRepository records;
    private final AttendanceCorrectionRepository corrections;
    private final CourseOfferingRepository offerings;
    private final StudentRepository students;
    private final LeaveRequestRepository leaves;
    private final RosterService rosters;
    private final StudentAccess studentAccess;
    private final StaffService staffService;
    private final CoverageService coverage;
    private final ApprovalService approvals;
    private final OrganizationService org;
    private final SessionViews sessionViews;
    private final PolicyService policy;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public AttendanceService(TeachingSessionRepository sessions, AttendanceRecordRepository records,
                             AttendanceCorrectionRepository corrections, CourseOfferingRepository offerings,
                             StudentRepository students, LeaveRequestRepository leaves, RosterService rosters,
                             StudentAccess studentAccess, StaffService staffService, CoverageService coverage,
                             ApprovalService approvals, OrganizationService org, SessionViews sessionViews, PolicyService policy,
                             CurrentUser currentUser, AuditService audit, NotificationService notifications, Lookups lookups,
                             JdbcTemplate jdbc, AppProperties props) {
        this.sessions = sessions;
        this.records = records;
        this.corrections = corrections;
        this.offerings = offerings;
        this.students = students;
        this.leaves = leaves;
        this.rosters = rosters;
        this.studentAccess = studentAccess;
        this.staffService = staffService;
        this.coverage = coverage;
        this.approvals = approvals;
        this.org = org;
        this.sessionViews = sessionViews;
        this.policy = policy;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ------------------------------------------------------------------ marking

    @Transactional(readOnly = true)
    public Sheet sheet(UUID sessionId) {
        AuthContext ctx = currentUser.get();
        TeachingSession s = sessions.findById(sessionId).orElseThrow(() -> ApiException.notFound("Session"));
        boolean assigned = isAssignedTeacher(ctx, s);
        boolean scheduled = isScheduledTeacher(ctx, s);
        UUID dept = org.departmentOfSection(s.getSectionId());
        if (!assigned && !scheduled && !ctx.hasInDepartment("attendance.view", dept)) throw ApiException.forbidden("Not your class");
        List<RosterEntry> roster = rosters.offeringRoster(s.getOfferingId(), s.getSessionDate());
        Map<UUID, AttendanceRecord> existing = new HashMap<>();
        records.findBySessionId(sessionId).forEach(r -> existing.put(r.getStudentId(), r));
        Set<UUID> onLeave = roster.isEmpty() ? Set.of() : leaves.findApprovedForStudentsOn(roster.stream().map(RosterEntry::studentId).toList(),
                s.getSessionDate()).stream().map(LeaveRequest::getStudentId).collect(Collectors.toSet());
        Set<UUID> pendingCorrections = new HashSet<>();
        existing.values().forEach(r -> corrections.findByRecordIdOrderByCreatedAtDesc(r.getId()).stream()
                .filter(c -> "PENDING".equals(c.getStatus())).findFirst().ifPresent(c -> pendingCorrections.add(r.getStudentId())));
        List<SheetRow> rows = new ArrayList<>();
        for (RosterEntry e : roster) {
            AttendanceRecord r = existing.get(e.studentId());
            rows.add(new SheetRow(e.studentId(), e.rollNo(), e.fullName(), r == null ? (onLeave.contains(e.studentId()) ? "EXCUSED" : null) : r.getStatus(),
                    r == null ? null : r.getOriginalStatus(), r == null ? null : r.getRemarks(), r == null ? null : r.getId(),
                    onLeave.contains(e.studentId()), pendingCorrections.contains(e.studentId())));
        }
        Instant opens = s.getStartAt().minus(EARLY_MARKING);
        Instant lockAt = lockTime(s);
        String message = null;
        boolean canMark = false;
        if ("CANCELLED".equals(s.getStatus())) message = "This class was cancelled";
        else if ("LOCKED".equals(s.getAttendanceStatus())) message = "Attendance is locked; request a correction to change it";
        else if (!assigned) message = scheduled ? "A substitute is teaching this class" : "Read-only view";
        else if (Instant.now().isBefore(opens)) message = "Marking opens 15 minutes before the class";
        else canMark = true;
        boolean canCorrect = "LOCKED".equals(s.getAttendanceStatus()) && (assigned || scheduled || ctx.hasInDepartment("attendance.correct_approve", dept));
        return new Sheet(sessionViews.of(s), rows, canMark, canCorrect, opens, lockAt, message);
    }

    public Sheet submit(UUID sessionId, SubmitRequest req) {
        AuthContext ctx = currentUser.require("attendance.mark");
        TeachingSession s = sessions.findForUpdate(sessionId).orElseThrow(() -> ApiException.notFound("Session"));
        if (!isAssignedTeacher(ctx, s)) throw ApiException.forbidden("Only the teacher assigned to this class can mark attendance");
        if ("CANCELLED".equals(s.getStatus())) throw ApiException.rule("cancelled", "This class was cancelled");
        if ("LOCKED".equals(s.getAttendanceStatus())) throw ApiException.rule("locked", "Attendance is locked; request a correction");
        Instant now = Instant.now();
        if (now.isBefore(s.getStartAt().minus(EARLY_MARKING))) throw ApiException.rule("too_early", "Marking opens 15 minutes before the class");
        if (now.isAfter(lockTime(s))) {
            lock(s);
            throw ApiException.rule("locked", "The marking window has closed; request a correction");
        }
        List<RosterEntry> roster = rosters.offeringRoster(s.getOfferingId(), s.getSessionDate());
        Set<UUID> rosterIds = roster.stream().map(RosterEntry::studentId).collect(Collectors.toSet());
        Map<UUID, Mark> marks = new HashMap<>();
        for (Mark m : req.marks()) {
            if (!rosterIds.contains(m.studentId())) throw ApiException.badRequest("not_on_roster", "A marked student is not on this class roster");
            if (marks.put(m.studentId(), m) != null) throw ApiException.badRequest("duplicate_mark", "A student is marked twice");
        }
        if (!marks.keySet().containsAll(rosterIds)) throw ApiException.badRequest("incomplete", "Mark every student on the roster");
        Map<UUID, AttendanceRecord> existing = new HashMap<>();
        records.findBySessionId(sessionId).forEach(r -> existing.put(r.getStudentId(), r));
        int changed = 0;
        for (Mark m : marks.values()) {
            AttendanceRecord r = existing.get(m.studentId());
            if (r == null) {
                r = new AttendanceRecord();
                r.setSessionId(sessionId);
                r.setStudentId(m.studentId());
            } else if (!r.getStatus().equals(m.status())) {
                if (r.getOriginalStatus() == null) r.setOriginalStatus(r.getStatus());
                r.setCorrectedAt(now);
                changed++;
            }
            r.setStatus(m.status());
            r.setRemarks(m.remarks());
            r.setMarkedBy(ctx.userId());
            r.setMarkedAt(now);
            records.save(r);
        }
        boolean resubmission = "SUBMITTED".equals(s.getAttendanceStatus());
        s.setStatus("CONDUCTED");
        s.setAttendanceStatus("SUBMITTED");
        s.setSubmittedAt(now);
        s.setSubmittedBy(ctx.userId());
        sessions.save(s);
        if (!s.getAssignedStaffId().equals(s.getScheduledStaffId())) coverage.markDelivered(sessionId);
        audit.record(resubmission ? "attendance.update" : "attendance.submit", "TeachingSession", sessionId,
                marks.size() + " students" + (resubmission ? ", " + changed + " changed" : ""));
        sendShortageAlerts(s, rosterIds);
        return sheet(sessionId);
    }

    private Instant lockTime(TeachingSession s) {
        return s.getEndAt().plus(Duration.ofHours(policy.getInt("attendance.lock_hours", 48)));
    }

    private void lock(TeachingSession s) {
        if ("SUBMITTED".equals(s.getAttendanceStatus())) {
            s.setAttendanceStatus("LOCKED");
            s.setLockedAt(Instant.now());
            sessions.save(s);
        }
    }

    /** Locks submitted attendance whose correction window has passed (scheduled). */
    public int lockExpired() {
        Instant cutoff = Instant.now().minus(Duration.ofHours(policy.getInt("attendance.lock_hours", 48)));
        List<TeachingSession> due = sessions.findSubmittedEndedBefore(cutoff);
        due.forEach(this::lock);
        return due.size();
    }

    private boolean isAssignedTeacher(AuthContext ctx, TeachingSession s) {
        return staffService.forUser(ctx.userId()).map(st -> st.getId().equals(s.getAssignedStaffId())).orElse(false);
    }

    private boolean isScheduledTeacher(AuthContext ctx, TeachingSession s) {
        return staffService.forUser(ctx.userId()).map(st -> st.getId().equals(s.getScheduledStaffId())).orElse(false);
    }

    /** Sessions the current teacher should mark: assigned, within the last few days, not yet submitted. */
    @Transactional(readOnly = true)
    public List<com.college.timetable.TimetableDtos.SessionView> pending() {
        Optional<Staff> me = staffService.forUser(currentUser.id());
        if (me.isEmpty()) return List.of();
        LocalDate today = LocalDate.now(props.zone());
        return sessionViews.of(sessions.findForStaff(me.get().getId(), today.minusDays(3), today).stream()
                .filter(s -> !"CANCELLED".equals(s.getStatus()) && "NOT_TAKEN".equals(s.getAttendanceStatus())).toList());
    }

    // ------------------------------------------------------------------ alerts

    /** Notifies students (and consenting guardians) below the alert threshold, at most once per subject per week. */
    private void sendShortageAlerts(TeachingSession s, Set<UUID> studentIds) {
        double alertAt = policy.getDecimal("attendance.shortage_alert_percent", "80").doubleValue();
        boolean excusedIn = policy.getBool("attendance.excused_in_denominator", false);
        List<TeachingSession> conducted = sessions.findConductedForOffering(s.getOfferingId());
        if (conducted.size() < 5) return;
        Set<UUID> conductedIds = conducted.stream().map(TeachingSession::getId).collect(Collectors.toSet());
        Map<UUID, List<AttendanceRecord>> byStudent = records.findBySessionIdIn(conductedIds).stream()
                .collect(Collectors.groupingBy(AttendanceRecord::getStudentId));
        String subject = lookups.offerings(List.of(s.getOfferingId())).get(s.getOfferingId());
        LocalDate today = LocalDate.now(props.zone());
        String week = today.getYear() + "-W" + today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
        for (UUID studentId : studentIds) {
            double pct = percent(byStudent.getOrDefault(studentId, List.of()), excusedIn);
            if (pct >= alertAt) continue;
            Student st = students.findById(studentId).orElseThrow();
            String key = "att-short:" + studentId + ":" + s.getOfferingId() + ":" + week;
            String text = String.format("Attendance in %s is %.1f%% (alert below %.0f%%)", subject, pct, alertAt);
            if (st.getUserId() != null) notifications.notify(st.getUserId(), "attendance", "Attendance shortage", text, "/attendance/me", key);
            jdbc.queryForList("""
                    select g.user_id from guardian_student_links l join guardians g on g.id = l.guardian_id
                    where l.student_id = ? and l.active and l.can_view_attendance and g.user_id is not null
                    """, UUID.class, studentId).forEach(u -> notifications.notify(u, "attendance",
                    "Attendance shortage: " + st.getFullName(), text, "/students/" + studentId, key));
        }
    }

    static double percent(List<AttendanceRecord> recs, boolean excusedInDenominator) {
        int present = 0;
        int excused = 0;
        for (AttendanceRecord r : recs) {
            if (PRESENTISH.contains(r.getStatus())) present++;
            else if ("EXCUSED".equals(r.getStatus())) excused++;
        }
        int denominator = recs.size() - (excusedInDenominator ? 0 : excused);
        return denominator <= 0 ? 100.0 : Math.round(present * 1000.0 / denominator) / 10.0;
    }

    // ------------------------------------------------------------------ corrections

    public CorrectionView requestCorrection(CorrectionRequest req) {
        AuthContext ctx = currentUser.get();
        AttendanceRecord r = records.findById(req.recordId()).orElseThrow(() -> ApiException.notFound("Attendance record"));
        TeachingSession s = sessions.findById(r.getSessionId()).orElseThrow();
        UUID dept = org.departmentOfSection(s.getSectionId());
        if (!isAssignedTeacher(ctx, s) && !isScheduledTeacher(ctx, s) && !ctx.hasInDepartment("attendance.correct_approve", dept)) {
            throw ApiException.forbidden("Only the class teacher or department can request corrections");
        }
        if (!"LOCKED".equals(s.getAttendanceStatus())) throw ApiException.rule("not_locked", "Attendance is still editable; resubmit it instead");
        if (r.getStatus().equals(req.toStatus())) throw ApiException.badRequest("no_change", "The record already has this status");
        AttendanceCorrection c = new AttendanceCorrection();
        c.setRecordId(r.getId());
        c.setFromStatus(r.getStatus());
        c.setToStatus(req.toStatus());
        c.setReason(req.reason());
        c.setRequestedBy(ctx.userId());
        try {
            c = corrections.saveAndFlush(c);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw ApiException.conflict("correction_pending", "A correction for this record is already pending");
        }
        String student = lookups.students(List.of(r.getStudentId())).get(r.getStudentId());
        ApprovalRequest ar = approvals.submitForSubject("ATTENDANCE_CORRECTION",
                "Attendance correction: " + student + " " + s.getSessionDate(), dept, null,
                Map.of("student", student, "session", lookups.offerings(List.of(s.getOfferingId())).get(s.getOfferingId()),
                        "date", s.getSessionDate().toString(), "from", r.getStatus(), "to", req.toStatus(), "reason", req.reason()),
                "AttendanceCorrection", c.getId());
        c.setApprovalRequestId(ar.getId());
        corrections.save(c);
        audit.record("attendance.correction_request", "AttendanceRecord", r.getId(), r.getStatus() + " → " + req.toStatus());
        return correctionView(c);
    }

    void applyCorrection(ApprovalRequest r, boolean approved) {
        AttendanceCorrection c = corrections.findById(r.getSubjectId()).orElseThrow();
        if (!"PENDING".equals(c.getStatus())) return;
        if (approved) {
            AttendanceRecord rec = records.findById(c.getRecordId()).orElseThrow();
            if (rec.getOriginalStatus() == null) rec.setOriginalStatus(rec.getStatus());
            rec.setStatus(c.getToStatus());
            rec.setCorrectedAt(Instant.now());
            records.save(rec);
            c.setStatus("APPROVED");
            c.setAppliedAt(Instant.now());
        } else {
            c.setStatus("REJECTED");
        }
        corrections.save(c);
    }

    @Transactional(readOnly = true)
    public List<CorrectionView> myCorrections() {
        return corrections.findByRequestedByOrderByCreatedAtDesc(currentUser.id()).stream().map(this::correctionView).toList();
    }

    private CorrectionView correctionView(AttendanceCorrection c) {
        AttendanceRecord r = records.findById(c.getRecordId()).orElseThrow();
        TeachingSession s = sessions.findById(r.getSessionId()).orElseThrow();
        return new CorrectionView(c.getId(), r.getId(), lookups.students(List.of(r.getStudentId())).get(r.getStudentId()),
                lookups.offerings(List.of(s.getOfferingId())).get(s.getOfferingId()), s.getSessionDate(), c.getFromStatus(),
                c.getToStatus(), c.getReason(), c.getStatus(), c.getApprovalRequestId(), c.getCreatedAt(), c.getAppliedAt());
    }

    // ------------------------------------------------------------------ reports

    @Transactional(readOnly = true)
    public StudentSummary studentSummary(UUID studentId) {
        AuthContext ctx = currentUser.get();
        Student st = students.findById(studentId).orElseThrow(() -> ApiException.notFound("Student"));
        if (!studentAccess.canViewArea(ctx, st, "attendance")) throw ApiException.notFound("Student");
        double min = policy.getDecimal("attendance.min_percent", "75").doubleValue();
        boolean excusedIn = policy.getBool("attendance.excused_in_denominator", false);
        List<CourseOffering> list = currentOfferings(st);
        List<SubjectStats> stats = new ArrayList<>();
        List<AttendanceRecord> all = new ArrayList<>();
        Map<UUID, String> labels = lookups.subjects(list.stream().map(CourseOffering::getSubjectId).toList());
        for (CourseOffering o : list) {
            Set<UUID> conducted = sessions.findConductedForOffering(o.getId()).stream().map(TeachingSession::getId).collect(Collectors.toSet());
            List<AttendanceRecord> recs = conducted.isEmpty() ? List.of() : records.findByStudentIdAndSessionIdIn(studentId, conducted);
            all.addAll(recs);
            double pct = percent(recs, excusedIn);
            stats.add(new SubjectStats(o.getId(), labels.get(o.getSubjectId()), recs.size(), count(recs, "PRESENT"), count(recs, "LATE"),
                    count(recs, "ABSENT"), count(recs, "EXCUSED"), pct, !recs.isEmpty() && pct < min));
        }
        stats.sort(java.util.Comparator.comparing(SubjectStats::subject, java.util.Comparator.nullsLast(String::compareTo)));
        return new StudentSummary(st.getId(), st.getFullName(), st.getRollNo(), percent(all, excusedIn), min, excusedIn, stats);
    }

    private List<CourseOffering> currentOfferings(Student st) {
        if (st.getSectionId() == null) return List.of();
        try {
            Term term = org.currentTerm(LocalDate.now(props.zone()));
            return offerings.findByTermIdAndSectionId(term.getId(), st.getSectionId());
        } catch (ApiException e) {
            return List.of();
        }
    }

    @Transactional(readOnly = true)
    public OfferingReport offeringReport(UUID offeringId) {
        AuthContext ctx = currentUser.get();
        CourseOffering o = offerings.findById(offeringId).orElseThrow(() -> ApiException.notFound("Offering"));
        boolean teacher = staffService.forUser(ctx.userId()).map(st -> st.getId().equals(o.getStaffId())).orElse(false);
        if (!teacher && !ctx.hasInDepartment("attendance.view", org.departmentOfSection(o.getSectionId()))) {
            throw ApiException.forbidden("Not allowed");
        }
        double min = policy.getDecimal("attendance.min_percent", "75").doubleValue();
        boolean excusedIn = policy.getBool("attendance.excused_in_denominator", false);
        List<TeachingSession> conducted = sessions.findConductedForOffering(offeringId);
        long cancelled = jdbc.queryForObject("select count(*) from teaching_sessions where offering_id = ? and status = 'CANCELLED' and origin <> 'RESCHEDULED'",
                Long.class, offeringId);
        Map<UUID, List<AttendanceRecord>> byStudent = conducted.isEmpty() ? Map.of() : records.findBySessionIdIn(
                conducted.stream().map(TeachingSession::getId).toList()).stream().collect(Collectors.groupingBy(AttendanceRecord::getStudentId));
        List<OfferingRow> rows = new ArrayList<>();
        for (RosterEntry e : rosters.offeringRoster(offeringId, LocalDate.now(props.zone()))) {
            List<AttendanceRecord> recs = byStudent.getOrDefault(e.studentId(), List.of());
            double pct = percent(recs, excusedIn);
            rows.add(new OfferingRow(e.studentId(), e.rollNo(), e.fullName(), recs.size(), count(recs, "PRESENT") + count(recs, "LATE"),
                    count(recs, "ABSENT"), count(recs, "EXCUSED"), pct, !recs.isEmpty() && pct < min));
        }
        return new OfferingReport(offeringId, lookups.offerings(List.of(offeringId)).get(offeringId), conducted.size(), (int) cancelled, min, rows);
    }

    /**
     * Attendance percentage per student for an offering, using the same denominator policy as the student and
     * offering reports. Internal use (exam eligibility); callers apply their own permission checks.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Double> offeringPercents(UUID offeringId) {
        boolean excusedIn = policy.getBool("attendance.excused_in_denominator", false);
        List<TeachingSession> conducted = sessions.findConductedForOffering(offeringId);
        Map<UUID, List<AttendanceRecord>> byStudent = conducted.isEmpty() ? Map.of() : records.findBySessionIdIn(
                conducted.stream().map(TeachingSession::getId).toList()).stream().collect(Collectors.groupingBy(AttendanceRecord::getStudentId));
        Map<UUID, Double> out = new java.util.HashMap<>();
        byStudent.forEach((student, recs) -> out.put(student, percent(recs, excusedIn)));
        return out;
    }

    private static int count(List<AttendanceRecord> recs, String status) {
        return (int) recs.stream().filter(r -> status.equals(r.getStatus())).count();
    }
}
