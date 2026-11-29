package com.college.leave;

import com.college.approvals.ApprovalDtos;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.leave.LeaveDtos.*;
import com.college.notifications.NotificationService;
import com.college.organization.AcademicYear;
import com.college.organization.AcademicYearRepository;
import com.college.organization.CalendarDayRepository;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.staff.Staff;
import com.college.staff.StaffRepository;
import com.college.students.Student;
import com.college.students.StudentAccess;
import com.college.students.StudentRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Leave requests for staff and students (PLAN.md 6.4). The leave decision runs through the approval engine;
 * coverage of affected classes is planned separately and its status is tracked independently.
 */
@Service
@Transactional
public class LeaveService {

    static final String SUBJECT = "LeaveRequest";

    private final LeaveRequestRepository leaves;
    private final LeaveTypeRepository types;
    private final LeaveBalanceRepository balances;
    private final AcademicYearRepository years;
    private final CalendarDayRepository calendar;
    private final StaffRepository staff;
    private final StudentRepository students;
    private final StudentAccess studentAccess;
    private final ApprovalService approvals;
    private final CoverageService coverage;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public LeaveService(LeaveRequestRepository leaves, LeaveTypeRepository types, LeaveBalanceRepository balances,
                        AcademicYearRepository years, CalendarDayRepository calendar, StaffRepository staff,
                        StudentRepository students, StudentAccess studentAccess, ApprovalService approvals,
                        CoverageService coverage, CurrentUser currentUser, AuditService audit,
                        NotificationService notifications, Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.leaves = leaves;
        this.types = types;
        this.balances = balances;
        this.years = years;
        this.calendar = calendar;
        this.staff = staff;
        this.students = students;
        this.studentAccess = studentAccess;
        this.approvals = approvals;
        this.coverage = coverage;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ------------------------------------------------------------------ types and balances

    @Transactional(readOnly = true)
    public List<LeaveTypeView> types() {
        currentUser.get();
        return types.findAllByOrderByName().stream().map(LeaveService::view).toList();
    }

    public LeaveTypeView saveType(UUID id, LeaveTypeRequest req) {
        currentUser.require("leave.manage");
        LeaveType t = id == null ? new LeaveType() : types.findById(id).orElseThrow(() -> ApiException.notFound("Leave type"));
        t.setCode(req.code().trim().toUpperCase());
        t.setName(req.name().trim());
        t.setAppliesTo(req.appliesTo());
        t.setAnnualQuota(req.annualQuota());
        if (req.paid() != null) t.setPaid(req.paid());
        if (req.requiresDocument() != null) t.setRequiresDocument(req.requiresDocument());
        if (req.allowHalfDay() != null) t.setAllowHalfDay(req.allowHalfDay());
        if (req.active() != null) t.setActive(req.active());
        t = types.save(t);
        audit.record(id == null ? "leave_type.create" : "leave_type.update", "LeaveType", t.getId(), t.getCode());
        return view(t);
    }

    @Transactional(readOnly = true)
    public List<BalanceView> balances(UUID userId) {
        AuthContext ctx = currentUser.get();
        UUID target = userId == null ? ctx.userId() : userId;
        if (!target.equals(ctx.userId()) && !ctx.has("leave.manage")) throw ApiException.forbidden("Not allowed");
        AcademicYear year = currentYear();
        boolean isStudent = students.findByUserId(target).isPresent();
        List<BalanceView> out = new ArrayList<>();
        for (LeaveType t : types.findAllByOrderByName()) {
            if (!t.isActive() || t.getAnnualQuota().signum() == 0) continue;
            if (isStudent != "STUDENT".equals(t.getAppliesTo())) continue;
            BigDecimal entitled = balances.findByUserIdAndAcademicYearId(target, year.getId()).stream()
                    .filter(b -> b.getLeaveTypeId().equals(t.getId())).findFirst().map(LeaveBalance::getEntitled).orElse(t.getAnnualQuota());
            BigDecimal used = balances.findByUserIdAndAcademicYearId(target, year.getId()).stream()
                    .filter(b -> b.getLeaveTypeId().equals(t.getId())).findFirst().map(LeaveBalance::getUsed).orElse(BigDecimal.ZERO);
            BigDecimal pending = pendingDays(target, t.getId(), year, null);
            out.add(new BalanceView(t.getId(), t.getCode(), t.getName(), entitled, used, pending, entitled.subtract(used).subtract(pending)));
        }
        return out;
    }

    // ------------------------------------------------------------------ requests

    public LeaveDetail request(LeaveRequestInput in) {
        AuthContext ctx = currentUser.require("leave.request");
        LeaveType type = types.findById(in.leaveTypeId()).filter(LeaveType::isActive).orElseThrow(() -> ApiException.notFound("Leave type"));
        Optional<Staff> st = staff.findByUserId(ctx.userId());
        Optional<Student> stu = students.findByUserId(ctx.userId());
        if (st.isEmpty() && stu.isEmpty()) throw ApiException.rule("no_record", "Leave can be requested by staff or students only");
        boolean studentLeave = stu.isPresent() && st.isEmpty();
        if (studentLeave != "STUDENT".equals(type.getAppliesTo())) throw ApiException.badRequest("wrong_leave_type", "This leave type does not apply to you");
        if (!studentLeave && "TEACHING".equals(type.getAppliesTo()) && !"TEACHING".equals(st.get().getStaffType())
                || !studentLeave && "NON_TEACHING".equals(type.getAppliesTo()) && !"NON_TEACHING".equals(st.get().getStaffType())) {
            throw ApiException.badRequest("wrong_leave_type", "This leave type does not apply to you");
        }
        LeaveRequest l = new LeaveRequest();
        l.setUserId(ctx.userId());
        st.ifPresent(s -> {
            l.setStaffId(s.getId());
            l.setDepartmentId(s.getDepartmentId());
        });
        stu.ifPresent(s -> {
            if (st.isEmpty()) {
                l.setStudentId(s.getId());
                l.setDepartmentId(studentAccess.departmentOf(s));
            }
        });
        apply(l, type, in);
        LeaveRequest saved = leaves.save(l);
        String requestType = studentLeave ? "STUDENT_LEAVE" : ("TEACHING".equals(st.get().getStaffType()) ? "LEAVE" : "LEAVE_STAFF");
        // Coverage rows are created before submission so the HOD can plan substitutes while deciding.
        coverage.createForLeave(saved);
        ApprovalRequest ar = approvals.submitForSubject(requestType, type.getName() + ": " + saved.getStartDate()
                        + (saved.getEndDate().equals(saved.getStartDate()) ? "" : " – " + saved.getEndDate()),
                saved.getDepartmentId(), saved.getDays(), Map.of("leaveType", type.getCode(), "startDate", saved.getStartDate().toString(),
                        "endDate", saved.getEndDate().toString(), "days", saved.getDays(), "reason", saved.getReason(),
                        "emergency", saved.isEmergency()), SUBJECT, saved.getId());
        LeaveRequest fresh = leaves.findById(saved.getId()).orElseThrow();
        fresh.setApprovalRequestId(ar.getId());
        if ("DRAFT".equals(fresh.getStatus())) fresh.setStatus("PENDING");
        leaves.save(fresh);
        audit.record("leave.request", SUBJECT, saved.getId(), type.getCode() + " " + saved.getDays() + " day(s)");
        return detailOf(ctx, fresh);
    }

    /** Revises a returned leave request; coverage is re-evaluated without deleting history. */
    public LeaveDetail revise(UUID id, LeaveRequestInput in) {
        AuthContext ctx = currentUser.get();
        LeaveRequest l = lock(id);
        if (!l.getUserId().equals(ctx.userId())) throw ApiException.forbidden("Only the requester can revise");
        if (!"RETURNED".equals(l.getStatus())) throw ApiException.rule("invalid_state", "Only returned leave can be revised");
        LeaveType type = types.findById(in.leaveTypeId()).orElseThrow(() -> ApiException.notFound("Leave type"));
        apply(l, type, in);
        leaves.save(l);
        coverage.reevaluate(l);
        ApprovalRequest ar = approvals.get(l.getApprovalRequestId());
        approvals.revise(ar.getId(), new ApprovalDtos.ReviseRequest(type.getName() + ": " + l.getStartDate()
                + (l.getEndDate().equals(l.getStartDate()) ? "" : " – " + l.getEndDate()), l.getDays(), null, "Leave revised", ar.getVersion()));
        approvals.submit(ar.getId());
        l.setStatus("PENDING");
        leaves.save(l);
        audit.record("leave.revise", SUBJECT, id, l.getStartDate() + " – " + l.getEndDate());
        return detailOf(ctx, l);
    }

    /** Requester cancels pending leave, or approved leave that has not started; balance and coverage are restored. */
    public LeaveDetail cancel(UUID id, String reason) {
        AuthContext ctx = currentUser.get();
        LeaveRequest l = lock(id);
        if (!l.getUserId().equals(ctx.userId())) throw ApiException.forbidden("Only the requester can cancel");
        LocalDate today = LocalDate.now(props.zone());
        if ("APPROVED".equals(l.getStatus()) && !l.getStartDate().isAfter(today)) {
            throw ApiException.rule("already_started", "Leave that has started cannot be cancelled; contact HR");
        }
        if (!List.of("PENDING", "RETURNED", "APPROVED").contains(l.getStatus())) {
            throw ApiException.rule("invalid_state", "This leave cannot be cancelled");
        }
        boolean wasApproved = "APPROVED".equals(l.getStatus());
        l.setStatus("CANCELLED");
        l.setCancelledReason(reason);
        leaves.save(l);
        if (l.getApprovalRequestId() != null) approvals.cancelForSubject(l.getApprovalRequestId(), reason);
        if (wasApproved) revertApprovedEffects(l);
        coverage.releaseForLeave(l, "Leave cancelled");
        audit.record("leave.cancel", SUBJECT, id, reason);
        return detailOf(ctx, l);
    }

    // ------------------------------------------------------------------ approval effects (called by handlers)

    void onApproved(ApprovalRequest r) {
        LeaveRequest l = bySubject(r);
        l.setStatus("APPROVED");
        applyBalance(l, true);
        leaves.save(l);
        markStaffAttendance(l);
        excuseStudentAbsences(l);
        if (l.getStaffId() != null && List.of("UNCOVERED", "PARTIAL").contains(l.getCoverageStatus())) {
            notifications.notifyRole("HOD", l.getDepartmentId(), "coverage", "Approved leave with uncovered classes",
                    lookups.users(List.of(l.getUserId())).get(l.getUserId()) + " · " + l.getStartDate(), "/leave/" + l.getId());
        }
    }

    void onClosedWithoutApproval(ApprovalRequest r, String status) {
        LeaveRequest l = bySubject(r);
        if ("CANCELLED".equals(l.getStatus())) return;
        l.setStatus(status);
        leaves.save(l);
        if (!"RETURNED".equals(status)) coverage.releaseForLeave(l, "Leave " + status.toLowerCase());
    }

    void onRevoked(ApprovalRequest r) {
        LeaveRequest l = bySubject(r);
        l.setStatus("CANCELLED");
        l.setCancelledReason("Approval revoked");
        leaves.save(l);
        revertApprovedEffects(l);
        coverage.releaseForLeave(l, "Leave approval revoked");
    }

    /** Elective leave cannot be finally approved while classes remain uncovered (policy); emergency leave can. */
    void beforeFinalApproval(ApprovalRequest r) {
        LeaveRequest l = bySubject(r);
        if (l.isEmergency() || l.getStaffId() == null) return;
        if (!coverage.requireCoverageForElective()) return;
        if (List.of("UNCOVERED", "PARTIAL").contains(l.getCoverageStatus())) {
            throw ApiException.rule("uncovered_classes", "Arrange substitutes for all affected classes before approving this leave");
        }
    }

    private void revertApprovedEffects(LeaveRequest l) {
        applyBalance(l, false);
        if (l.getStaffId() != null) {
            jdbc.update("delete from staff_attendance where staff_id = ? and source = 'LEAVE' and day between ? and ? and day >= ?",
                    l.getStaffId(), l.getStartDate(), l.getEndDate(), LocalDate.now(props.zone()));
        }
    }

    private void applyBalance(LeaveRequest l, boolean consume) {
        LeaveType t = types.findById(l.getLeaveTypeId()).orElseThrow();
        if (t.getAnnualQuota().signum() == 0) return;
        if (consume == l.isBalanceApplied()) return; // idempotent
        AcademicYear year = currentYear();
        LeaveBalance b = balances.findForUpdate(l.getUserId(), t.getId(), year.getId()).orElseGet(() -> {
            LeaveBalance nb = new LeaveBalance();
            nb.setUserId(l.getUserId());
            nb.setLeaveTypeId(t.getId());
            nb.setAcademicYearId(year.getId());
            nb.setEntitled(t.getAnnualQuota());
            return balances.saveAndFlush(nb);
        });
        b.setUsed(consume ? b.getUsed().add(l.getDays()) : b.getUsed().subtract(l.getDays()).max(BigDecimal.ZERO));
        balances.save(b);
        l.setBalanceApplied(consume);
    }

    private void markStaffAttendance(LeaveRequest l) {
        if (l.getStaffId() == null) return;
        for (LocalDate d = l.getStartDate(); !d.isAfter(l.getEndDate()); d = d.plusDays(1)) {
            if (!isWorkingDay(d)) continue;
            boolean half = (d.equals(l.getStartDate()) && !"FULL".equals(l.getStartHalf())) || (d.equals(l.getEndDate()) && !"FULL".equals(l.getEndHalf()));
            jdbc.update("""
                    insert into staff_attendance (id, staff_id, day, status, source, remarks, recorded_by, recorded_at)
                    values (?, ?, ?, ?, 'LEAVE', ?, ?, ?) on conflict (staff_id, day) do nothing
                    """, UUID.randomUUID(), l.getStaffId(), d, half ? "HALF_DAY" : "ON_LEAVE", "Approved leave",
                    currentUser.findId().orElse(null), Timestamp.from(Instant.now()));
        }
    }

    /** Approved student leave excuses absences already marked in the period (original value preserved). */
    private void excuseStudentAbsences(LeaveRequest l) {
        if (l.getStudentId() == null) return;
        jdbc.update("""
                update attendance_records r set original_status = coalesce(r.original_status, r.status), status = 'EXCUSED',
                       corrected_at = now(), remarks = 'Approved leave', version = r.version + 1
                from teaching_sessions s where s.id = r.session_id and r.student_id = ? and r.status = 'ABSENT'
                  and s.session_date between ? and ?
                """, l.getStudentId(), l.getStartDate(), l.getEndDate());
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public List<LeaveSummary> mine() {
        UUID me = currentUser.id();
        return summaries(leaves.findByUserIdOrderByStartDateDesc(me));
    }

    /** Leave of others for HODs (department) and HR/principal (college-wide). */
    @Transactional(readOnly = true)
    public List<LeaveSummary> search(String status, LocalDate from, LocalDate to) {
        AuthContext ctx = currentUser.requireAny("leave.approve", "leave.manage", "coverage.manage");
        Set<UUID> scope = new HashSet<>();
        boolean all = ctx.hasCollegeWide("leave.approve") || ctx.hasCollegeWide("leave.manage");
        if (!all) {
            ctx.grants().stream().filter(g -> g.departmentId() != null
                    && (g.permissions().contains("leave.approve") || g.permissions().contains("coverage.manage")))
                    .forEach(g -> scope.add(g.departmentId()));
        }
        LocalDate f = from == null ? LocalDate.now(props.zone()).minusDays(30) : from;
        LocalDate t = to == null ? LocalDate.now(props.zone()).plusDays(90) : to;
        return summaries(leaves.search(!all, scope.isEmpty() ? Set.of(new UUID(0, 0)) : scope, blank(status), f, t));
    }

    @Transactional(readOnly = true)
    public LeaveDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        LeaveRequest l = leaves.findById(id).orElseThrow(() -> ApiException.notFound("Leave"));
        if (!canView(ctx, l)) throw ApiException.notFound("Leave");
        return detailOf(ctx, l);
    }

    boolean canView(AuthContext ctx, LeaveRequest l) {
        if (l.getUserId().equals(ctx.userId())) return true;
        if (ctx.hasCollegeWide("leave.manage") || ctx.hasCollegeWide("leave.approve")) return true;
        if (l.getDepartmentId() != null && (ctx.hasInDepartment("leave.approve", l.getDepartmentId())
                || ctx.hasInDepartment("coverage.manage", l.getDepartmentId()))) return true;
        return l.getApprovalRequestId() != null && approvals.canView(ctx, approvals.get(l.getApprovalRequestId()));
    }

    LeaveDetail detailOf(AuthContext ctx, LeaveRequest l) {
        List<String> actions = new ArrayList<>();
        LocalDate today = LocalDate.now(props.zone());
        if (l.getUserId().equals(ctx.userId())) {
            if ("RETURNED".equals(l.getStatus())) actions.add("REVISE");
            if (List.of("PENDING", "RETURNED").contains(l.getStatus()) || ("APPROVED".equals(l.getStatus()) && l.getStartDate().isAfter(today))) {
                actions.add("CANCEL");
            }
            if (l.getStaffId() != null && List.of("PENDING", "APPROVED").contains(l.getStatus())) actions.add("HANDOVER");
        }
        boolean plan = l.getDepartmentId() != null && ctx.hasInDepartment("coverage.manage", l.getDepartmentId())
                && List.of("PENDING", "APPROVED", "RETURNED").contains(l.getStatus());
        return new LeaveDetail(summaries(List.of(l)).get(0), l.getHandoverNotes(), l.getCancelledReason(),
                coverage.viewsForLeave(l.getId()), actions, plan);
    }

    public LeaveDetail updateHandover(UUID id, String notes) {
        AuthContext ctx = currentUser.get();
        LeaveRequest l = lock(id);
        if (!l.getUserId().equals(ctx.userId())) throw ApiException.forbidden("Only the requester can edit handover notes");
        l.setHandoverNotes(notes);
        leaves.save(l);
        coverage.updateHandover(l, notes);
        return detailOf(ctx, l);
    }

    // ------------------------------------------------------------------ helpers

    private void apply(LeaveRequest l, LeaveType type, LeaveRequestInput in) {
        if (in.endDate().isBefore(in.startDate())) throw ApiException.badRequest("invalid_dates", "End date precedes start date");
        if (in.startDate().isBefore(LocalDate.now(props.zone()).minusDays(7))) {
            throw ApiException.badRequest("too_old", "Leave more than a week in the past must be recorded by HR");
        }
        if (in.startDate().plusDays(180).isBefore(in.endDate())) throw ApiException.badRequest("too_long", "Leave is limited to 180 days per request");
        String startHalf = in.startHalf() == null ? "FULL" : in.startHalf();
        String endHalf = in.endHalf() == null ? "FULL" : in.endHalf();
        if (!type.isAllowHalfDay() && (!"FULL".equals(startHalf) || !"FULL".equals(endHalf))) {
            throw ApiException.badRequest("no_half_day", type.getName() + " cannot be taken as half days");
        }
        if (!in.startDate().equals(in.endDate()) && ("FIRST_HALF".equals(startHalf) || "SECOND_HALF".equals(endHalf))) {
            throw ApiException.badRequest("invalid_halves", "Multi-day leave can start in the second half and end in the first half only");
        }
        BigDecimal days = countDays(in.startDate(), in.endDate(), startHalf, endHalf);
        if (days.signum() <= 0) throw ApiException.badRequest("no_working_days", "The selected dates contain no working days");
        UUID exclude = l.getId();
        if (!leaves.findOverlapping(l.getUserId(), in.startDate(), in.endDate(), exclude).isEmpty()) {
            throw ApiException.conflict("overlapping_leave", "You already have leave in this period");
        }
        if (type.getAnnualQuota().signum() > 0) {
            AcademicYear year = currentYear();
            BigDecimal entitled = balances.findByUserIdAndAcademicYearId(l.getUserId(), year.getId()).stream()
                    .filter(b -> b.getLeaveTypeId().equals(type.getId())).findFirst().map(b -> b.getEntitled().subtract(b.getUsed()))
                    .orElse(type.getAnnualQuota());
            BigDecimal available = entitled.subtract(pendingDays(l.getUserId(), type.getId(), year, exclude));
            if (available.compareTo(days) < 0) {
                throw ApiException.rule("insufficient_balance", "Only " + available.stripTrailingZeros().toPlainString() + " day(s) of " + type.getName() + " available");
            }
        }
        l.setLeaveTypeId(type.getId());
        l.setStartDate(in.startDate());
        l.setEndDate(in.endDate());
        l.setStartHalf(startHalf);
        l.setEndHalf(endHalf);
        l.setDays(days);
        l.setReason(in.reason().trim());
        l.setEmergency(Boolean.TRUE.equals(in.emergency()));
        l.setHandoverNotes(in.handoverNotes());
    }

    BigDecimal countDays(LocalDate start, LocalDate end, String startHalf, String endHalf) {
        BigDecimal days = BigDecimal.ZERO;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) if (isWorkingDay(d)) days = days.add(BigDecimal.ONE);
        if (start.equals(end)) {
            return !"FULL".equals(startHalf) && isWorkingDay(start) ? new BigDecimal("0.5") : days;
        }
        if (!"FULL".equals(startHalf) && isWorkingDay(start)) days = days.subtract(new BigDecimal("0.5"));
        if (!"FULL".equals(endHalf) && isWorkingDay(end)) days = days.subtract(new BigDecimal("0.5"));
        return days;
    }

    private boolean isWorkingDay(LocalDate d) {
        return d.getDayOfWeek() != DayOfWeek.SUNDAY && !calendar.isHoliday(d, null);
    }

    private BigDecimal pendingDays(UUID userId, UUID typeId, AcademicYear year, UUID exclude) {
        BigDecimal v = jdbc.queryForObject("""
                select coalesce(sum(days), 0) from leave_requests where user_id = ? and leave_type_id = ? and status in ('PENDING','RETURNED')
                  and start_date between ? and ? and (cast(? as uuid) is null or id <> ?)
                """, BigDecimal.class, userId, typeId, year.getStartDate(), year.getEndDate(), exclude, exclude);
        return v == null ? BigDecimal.ZERO : v;
    }

    private AcademicYear currentYear() {
        return years.findByCurrentTrue().orElseThrow(() -> ApiException.rule("no_current_year", "No current academic year"));
    }

    private LeaveRequest bySubject(ApprovalRequest r) {
        return leaves.findById(r.getSubjectId()).orElseThrow(() -> new IllegalStateException("Leave missing for request " + r.getId()));
    }

    private LeaveRequest lock(UUID id) {
        return leaves.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Leave"));
    }

    List<LeaveSummary> summaries(List<LeaveRequest> list) {
        Map<UUID, String> users = lookups.users(list.stream().map(LeaveRequest::getUserId).toList());
        Map<UUID, String> depts = lookups.departments(list.stream().map(LeaveRequest::getDepartmentId).toList());
        Map<UUID, String> typeNames = new java.util.HashMap<>();
        types.findAll().forEach(t -> typeNames.put(t.getId(), t.getName()));
        return list.stream().map(l -> new LeaveSummary(l.getId(), l.getUserId(), users.get(l.getUserId()), l.getStaffId(), l.getStudentId(),
                l.getDepartmentId(), depts.get(l.getDepartmentId()), typeNames.get(l.getLeaveTypeId()), l.getStartDate(), l.getEndDate(),
                l.getStartHalf(), l.getEndHalf(), l.getDays(), l.getReason(), l.isEmergency(), l.getStatus(), l.getCoverageStatus(),
                l.getApprovalRequestId(), l.getCreatedAt(), l.getVersion())).toList();
    }

    private static LeaveTypeView view(LeaveType t) {
        return new LeaveTypeView(t.getId(), t.getCode(), t.getName(), t.getAppliesTo(), t.getAnnualQuota(), t.isPaid(),
                t.isRequiresDocument(), t.isAllowHalfDay(), t.isActive(), t.getVersion());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
