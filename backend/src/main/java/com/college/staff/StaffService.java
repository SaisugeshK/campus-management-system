package com.college.staff;

import com.college.academics.CourseOffering;
import com.college.academics.CourseOfferingRepository;
import com.college.identity.domain.User;
import com.college.identity.domain.UserRepository;
import com.college.identity.domain.UserRole;
import com.college.identity.domain.UserRoleRepository;
import com.college.identity.service.UserAdminService;
import com.college.notifications.NotificationService;
import com.college.organization.OrganizationService;
import com.college.organization.Term;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import com.college.shared.web.PageResponse;
import com.college.shared.web.Paging;
import com.college.staff.StaffDtos.*;
import com.college.timetable.TeachingSessionRepository;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Staff records, department assignments, qualifications, workload, onboarding and exit clearance.
 * HR (staff.manage, college-wide) edits; HODs see their department; everyone sees their own record.
 */
@Service
@Transactional
public class StaffService {

    static final List<String[]> ONBOARDING_ITEMS = List.of(
            new String[]{"Collect joining documents and ID proof", "HR"},
            new String[]{"Create email account and portal access", "HR"},
            new String[]{"Department induction and timetable briefing", "HOD"},
            new String[]{"Issue library card", "LIBRARIAN"},
            new String[]{"Allocate workstation / lab access", "RESOURCE_MANAGER"});
    static final List<String[]> EXIT_ITEMS = List.of(
            new String[]{"Return library books / clear fines", "LIBRARIAN"},
            new String[]{"Return assets and equipment", "RESOURCE_MANAGER"},
            new String[]{"Clear advances and dues", "ACCOUNTANT"},
            new String[]{"Hand over classes, marks and records", "HOD"},
            new String[]{"Final settlement and relieving letter", "HR"});

    private final StaffRepository staff;
    private final StaffQualificationRepository qualifications;
    private final StaffAssignmentRepository assignments;
    private final ClearanceItemRepository clearance;
    private final UserRepository users;
    private final UserRoleRepository userRoles;
    private final UserAdminService userAdmin;
    private final CourseOfferingRepository offerings;
    private final TeachingSessionRepository sessions;
    private final OrganizationService org;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SequenceService sequences;
    private final Lookups lookups;
    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties props;

    public StaffService(StaffRepository staff, StaffQualificationRepository qualifications,
                        StaffAssignmentRepository assignments, ClearanceItemRepository clearance, UserRepository users,
                        UserRoleRepository userRoles, UserAdminService userAdmin, CourseOfferingRepository offerings,
                        TeachingSessionRepository sessions, OrganizationService org, CurrentUser currentUser,
                        AuditService audit, NotificationService notifications, SequenceService sequences, Lookups lookups,
                        NamedParameterJdbcTemplate jdbc, AppProperties props) {
        this.staff = staff;
        this.qualifications = qualifications;
        this.assignments = assignments;
        this.clearance = clearance;
        this.users = users;
        this.userRoles = userRoles;
        this.userAdmin = userAdmin;
        this.offerings = offerings;
        this.sessions = sessions;
        this.org = org;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.sequences = sequences;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ------------------------------------------------------------------ access

    public boolean canView(AuthContext ctx, Staff s) {
        return ctx.isUser(s.getUserId()) || ctx.hasInDepartment("staff.view", s.getDepartmentId());
    }

    private boolean canManage(AuthContext ctx) {
        return ctx.hasCollegeWide("staff.manage");
    }

    @Transactional(readOnly = true)
    public Optional<Staff> forUser(UUID userId) {
        return staff.findByUserId(userId);
    }

    /** The current user's staff record or a 422 explaining that the action needs one. */
    @Transactional(readOnly = true)
    public Staff mine() {
        return staff.findByUserId(currentUser.id())
                .orElseThrow(() -> ApiException.rule("not_staff", "This action requires a staff record"));
    }

    @Transactional(readOnly = true)
    public Staff get(UUID id) {
        return staff.findById(id).orElseThrow(() -> ApiException.notFound("Staff member"));
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponse<StaffSummary> search(String q, UUID departmentId, String staffType, String status, Integer page, Integer size) {
        AuthContext ctx = currentUser.require("staff.view");
        Set<UUID> scope = ctx.departmentScope("staff.view");
        var pageable = Paging.of(page, size, null, Set.of(), null);
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("q", Paging.like(q)).addValue("dept", departmentId).addValue("type", blank(staffType))
                .addValue("status", blank(status)).addValue("scoped", scope != null)
                .addValue("scope", scope == null || scope.isEmpty() ? Set.of(new UUID(0, 0)) : scope)
                .addValue("limit", pageable.getPageSize()).addValue("offset", pageable.getOffset());
        String where = """
                where (cast(:q as varchar) is null or lower(s.full_name) like :q escape '!' or lower(s.email) like :q escape '!'
                       or lower(s.employee_no) like :q escape '!')
                  and (cast(:dept as uuid) is null or s.department_id = :dept)
                  and (cast(:type as varchar) is null or s.staff_type = :type)
                  and (cast(:status as varchar) is null or s.status = :status)
                  and (:scoped = false or s.department_id in (:scope))
                """;
        Long total = jdbc.queryForObject("select count(*) from staff s " + where, p, Long.class);
        List<StaffSummary> items = jdbc.query("""
                select s.*, d.name as dept_name from staff s join departments d on d.id = s.department_id
                """ + where + " order by s.full_name limit :limit offset :offset", p, (rs, i) -> new StaffSummary(
                (UUID) rs.getObject("id"), (UUID) rs.getObject("user_id"), rs.getString("employee_no"), rs.getString("full_name"),
                rs.getString("email"), rs.getString("phone"), rs.getString("staff_type"), rs.getString("designation"),
                (UUID) rs.getObject("department_id"), rs.getString("dept_name"), rs.getString("status"),
                rs.getDate("joining_date").toLocalDate()));
        long t = total == null ? 0 : total;
        return new PageResponse<>(items, pageable.getPageNumber(), pageable.getPageSize(), t,
                (int) Math.ceil((double) t / pageable.getPageSize()));
    }

    @Transactional(readOnly = true)
    public StaffDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        Staff s = get(id);
        if (!canView(ctx, s)) throw ApiException.forbidden("You cannot view this staff record");
        return detailOf(ctx, s);
    }

    private StaffDetail detailOf(AuthContext ctx, Staff s) {
        Map<UUID, String> depts = lookups.departments(List.of(s.getDepartmentId()));
        List<StaffAssignment> history = assignments.findByStaffIdOrderByFromDateDesc(s.getId());
        Map<UUID, String> histDepts = lookups.departments(history.stream().map(StaffAssignment::getDepartmentId).toList());
        return new StaffDetail(summary(s, depts.get(s.getDepartmentId())), s.getDateOfBirth(), s.getGender(), s.getSpecialization(),
                s.getMaxWeeklyHours(), s.getExitDate(),
                qualifications.findByStaffIdOrderByYearCompletedDesc(s.getId()).stream()
                        .map(q -> new Qualification(q.getId(), q.getDegree(), q.getInstitution(), q.getYearCompleted(), q.getSpecialization())).toList(),
                history.stream().map(a -> new AssignmentHistory(a.getId(), a.getDepartmentId(), histDepts.get(a.getDepartmentId()),
                        a.getDesignation(), a.getFromDate(), a.getToDate(), a.getNote())).toList(),
                clearanceViews(ctx, s, "ONBOARDING"), clearanceViews(ctx, s, "EXIT"),
                workload(s), canManage(ctx), s.getVersion());
    }

    private List<ClearanceView> clearanceViews(AuthContext ctx, Staff s, String kind) {
        List<ClearanceItem> items = clearance.findByStaffIdAndKindOrderByCreatedAtAsc(s.getId(), kind);
        Map<UUID, String> names = lookups.users(items.stream().map(ClearanceItem::getDoneBy).toList());
        return items.stream().map(c -> new ClearanceView(c.getId(), c.getKind(), c.getItem(), c.getOwnerRole(), c.getStatus(),
                c.getNote(), names.get(c.getDoneBy()), c.getDoneAt(), canCompleteClearance(ctx, s, c))).toList();
    }

    private boolean canCompleteClearance(AuthContext ctx, Staff s, ClearanceItem c) {
        if (canManage(ctx)) return true;
        if ("HOD".equals(c.getOwnerRole())) return ctx.hasRoleInDepartment("HOD", s.getDepartmentId());
        return ctx.hasRole(c.getOwnerRole());
    }

    /** Weekly teaching load from allocated offerings in the current term plus this week's substitutions. */
    @Transactional(readOnly = true)
    public Workload workload(Staff s) {
        LocalDate today = LocalDate.now(props.zone());
        List<CourseOffering> current = new ArrayList<>();
        try {
            Term term = org.currentTerm(today);
            current = offerings.findByTermIdAndStaffId(term.getId(), s.getId());
        } catch (ApiException ignored) {
            // no active term
        }
        Integer hours = current.isEmpty() ? 0 : jdbc.queryForObject(
                "select coalesce(sum(weekly_hours),0) from subjects where id in (:ids)",
                new MapSqlParameterSource("ids", current.stream().map(CourseOffering::getSubjectId).toList()), Integer.class);
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var week = sessions.findForStaff(s.getId(), monday, monday.plusDays(6)).stream()
                .filter(x -> !"CANCELLED".equals(x.getStatus())).toList();
        int subs = (int) week.stream().filter(x -> !x.getScheduledStaffId().equals(x.getAssignedStaffId())).count();
        return new Workload(s.getMaxWeeklyHours(), hours == null ? 0 : hours, subs, week.size(),
                lookups.offerings(current.stream().map(CourseOffering::getId).toList()).values().stream().sorted().toList());
    }

    // ------------------------------------------------------------------ commands

    public StaffDetail create(StaffRequest req) {
        AuthContext ctx = currentUser.require("staff.manage");
        org.department(req.departmentId());
        String email = User.normalizeEmail(req.email());
        if (jdbc.queryForObject("select count(*) from staff where lower(email) = :e", new MapSqlParameterSource("e", email), Integer.class) > 0) {
            throw ApiException.conflict("duplicate_staff", "A staff record with this email already exists");
        }
        Staff s = new Staff();
        s.setEmployeeNo(sequences.format("EMP", 5, sequences.next("staff.employee_no")));
        apply(s, req);
        s.setStatus("ONBOARDING");
        String role = "TEACHING".equals(req.staffType()) ? "FACULTY" : null;
        User u = role != null
                ? userAdmin.createInvitedAccount(email, s.getFullName(), s.getPhone(), role, s.getDepartmentId(), !Boolean.FALSE.equals(req.sendInvitation()))
                : userAdmin.createInvitedAccountWithoutRole(email, s.getFullName(), s.getPhone(), !Boolean.FALSE.equals(req.sendInvitation()));
        s.setUserId(u.getId());
        s = staff.save(s);
        StaffAssignment a = new StaffAssignment();
        a.setStaffId(s.getId());
        a.setDepartmentId(s.getDepartmentId());
        a.setDesignation(s.getDesignation());
        a.setFromDate(s.getJoiningDate());
        a.setNote("Joined");
        a.setCreatedBy(ctx.userId());
        assignments.save(a);
        for (String[] item : ONBOARDING_ITEMS) addClearance(s, "ONBOARDING", item[0], item[1]);
        audit.record("staff.create", "Staff", s.getId(), s.getEmployeeNo() + " " + s.getFullName());
        return detailOf(ctx, s);
    }

    public StaffDetail update(UUID id, StaffRequest req) {
        AuthContext ctx = currentUser.require("staff.manage");
        Staff s = get(id);
        if (req.version() != null && !req.version().equals(s.getVersion())) {
            throw ApiException.conflict("concurrent_modification", "Record changed; reload and try again");
        }
        if (!s.getDepartmentId().equals(req.departmentId())) {
            throw ApiException.badRequest("use_transfer", "Use the transfer action to change department");
        }
        apply(s, req);
        staff.save(s);
        audit.record("staff.update", "Staff", s.getId(), s.getFullName());
        return detailOf(ctx, s);
    }

    private void apply(Staff s, StaffRequest req) {
        s.setFullName(req.fullName().trim());
        s.setEmail(User.normalizeEmail(req.email()));
        s.setPhone(req.phone());
        s.setStaffType(req.staffType());
        s.setDesignation(req.designation().trim());
        s.setDepartmentId(req.departmentId());
        s.setJoiningDate(req.joiningDate());
        s.setDateOfBirth(req.dateOfBirth());
        s.setGender(req.gender());
        s.setSpecialization(req.specialization());
        if (req.maxWeeklyHours() != null) s.setMaxWeeklyHours(req.maxWeeklyHours());
    }

    /** Effective-dated department transfer; also moves department-scoped role grants. */
    public StaffDetail transfer(UUID id, TransferRequest req) {
        AuthContext ctx = currentUser.require("staff.manage");
        Staff s = staff.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Staff member"));
        org.department(req.departmentId());
        if (s.getDepartmentId().equals(req.departmentId())) throw ApiException.rule("same_department", "Already in this department");
        for (StaffAssignment open : assignments.findByStaffIdOrderByFromDateDesc(id)) {
            if (open.getToDate() == null && !open.getFromDate().isBefore(req.effectiveFrom())) {
                throw ApiException.rule("transfer_date", "The transfer must take effect after " + open.getFromDate()
                        + ", when the current assignment started");
            }
        }
        for (StaffAssignment a : assignments.findByStaffIdOrderByFromDateDesc(id)) {
            if (a.getToDate() == null) {
                a.setToDate(req.effectiveFrom().minusDays(1));
                assignments.save(a);
            }
        }
        StaffAssignment a = new StaffAssignment();
        a.setStaffId(id);
        a.setDepartmentId(req.departmentId());
        a.setDesignation(req.designation());
        a.setFromDate(req.effectiveFrom());
        a.setNote(req.note());
        a.setCreatedBy(ctx.userId());
        assignments.save(a);
        UUID oldDept = s.getDepartmentId();
        if (s.getUserId() != null) {
            for (UserRole ur : userRoles.findActiveAssignments(s.getUserId())) {
                if (oldDept.equals(ur.getDepartmentId()) && "FACULTY".equals(ur.getRole().getCode())
                        && !ur.getValidFrom().isBefore(req.effectiveFrom())) {
                    // The grant only starts on or after the transfer date: move it rather than end it before it began.
                    ur.setDepartmentId(req.departmentId());
                    userRoles.save(ur);
                } else if (oldDept.equals(ur.getDepartmentId()) && "FACULTY".equals(ur.getRole().getCode())) {
                    ur.setValidTo(req.effectiveFrom().minusDays(1));
                    userRoles.save(ur);
                    UserRole next = new UserRole();
                    next.setUserId(s.getUserId());
                    next.setRole(ur.getRole());
                    next.setDepartmentId(req.departmentId());
                    next.setValidFrom(req.effectiveFrom());
                    next.setAssignedBy(ctx.userId());
                    userRoles.save(next);
                }
            }
        }
        s.setDepartmentId(req.departmentId());
        s.setDesignation(req.designation());
        staff.save(s);
        audit.record("staff.transfer", "Staff", id, "Transferred", Map.of("from", oldDept, "to", req.departmentId(),
                "effective", req.effectiveFrom().toString()));
        return detailOf(ctx, s);
    }

    public StaffDetail addQualification(UUID id, QualificationRequest req) {
        AuthContext ctx = currentUser.get();
        Staff s = get(id);
        if (!canManage(ctx) && !ctx.isUser(s.getUserId())) throw ApiException.forbidden("Not allowed");
        StaffQualification q = new StaffQualification();
        q.setStaffId(id);
        q.setDegree(req.degree().trim());
        q.setInstitution(req.institution().trim());
        q.setYearCompleted(req.yearCompleted());
        q.setSpecialization(req.specialization());
        qualifications.save(q);
        audit.record("staff.qualification_add", "Staff", id, q.getDegree());
        return detailOf(ctx, s);
    }

    public StaffDetail removeQualification(UUID id, UUID qualificationId) {
        AuthContext ctx = currentUser.get();
        Staff s = get(id);
        if (!canManage(ctx) && !ctx.isUser(s.getUserId())) throw ApiException.forbidden("Not allowed");
        StaffQualification q = qualifications.findById(qualificationId).filter(x -> x.getStaffId().equals(id))
                .orElseThrow(() -> ApiException.notFound("Qualification"));
        qualifications.delete(q);
        audit.record("staff.qualification_remove", "Staff", id, q.getDegree());
        return detailOf(ctx, s);
    }

    public StaffDetail activate(UUID id) {
        AuthContext ctx = currentUser.require("staff.manage");
        Staff s = get(id);
        if (!"ONBOARDING".equals(s.getStatus())) throw ApiException.rule("invalid_state", "Only onboarding staff can be activated");
        s.setStatus("ACTIVE");
        staff.save(s);
        audit.record("staff.activate", "Staff", id, "Onboarding completed");
        return detailOf(ctx, s);
    }

    /** Starts exit clearance; access ends when HR completes the exit. */
    public StaffDetail startExit(UUID id, ExitRequest req) {
        AuthContext ctx = currentUser.require("staff.manage");
        Staff s = staff.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Staff member"));
        if ("EXITING".equals(s.getStatus()) || "EXITED".equals(s.getStatus())) throw ApiException.rule("invalid_state", "Exit already started");
        s.setStatus("EXITING");
        s.setExitDate(req.lastWorkingDay());
        staff.save(s);
        for (String[] item : EXIT_ITEMS) {
            addClearance(s, "EXIT", item[0], item[1]);
            notifications.notifyRole(item[1], "HOD".equals(item[1]) ? s.getDepartmentId() : null, "staff",
                    "Exit clearance: " + s.getFullName(), item[0], "/staff/" + s.getId());
        }
        audit.record("staff.exit_start", "Staff", id, req.reason() == null ? "Exit started" : req.reason());
        return detailOf(ctx, s);
    }

    public StaffDetail updateClearance(UUID id, UUID itemId, ClearanceUpdate req) {
        AuthContext ctx = currentUser.get();
        Staff s = get(id);
        ClearanceItem c = clearance.findById(itemId).filter(x -> x.getStaffId().equals(id))
                .orElseThrow(() -> ApiException.notFound("Clearance item"));
        if (!canCompleteClearance(ctx, s, c)) throw ApiException.forbidden("This item belongs to another office");
        if ("WAIVED".equals(req.status()) && !canManage(ctx)) throw ApiException.forbidden("Only HR can waive items");
        c.setStatus(req.status());
        c.setNote(req.note());
        c.setDoneBy("PENDING".equals(req.status()) ? null : ctx.userId());
        c.setDoneAt("PENDING".equals(req.status()) ? null : Instant.now());
        clearance.save(c);
        audit.record("staff.clearance", "Staff", id, c.getItem() + " → " + req.status());
        return detailOf(ctx, s);
    }

    public StaffDetail completeExit(UUID id) {
        AuthContext ctx = currentUser.require("staff.manage");
        Staff s = staff.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Staff member"));
        if (!"EXITING".equals(s.getStatus())) throw ApiException.rule("invalid_state", "Exit has not been started");
        boolean open = clearance.findByStaffIdAndKindOrderByCreatedAtAsc(id, "EXIT").stream().anyMatch(c -> "PENDING".equals(c.getStatus()));
        if (open) throw ApiException.rule("clearance_pending", "All exit clearance items must be done or waived");
        LocalDate last = s.getExitDate() == null ? LocalDate.now(props.zone()) : s.getExitDate();
        s.setStatus("EXITED");
        staff.save(s);
        for (StaffAssignment a : assignments.findByStaffIdOrderByFromDateDesc(id)) {
            if (a.getToDate() == null) {
                a.setToDate(last);
                assignments.save(a);
            }
        }
        if (s.getUserId() != null) {
            for (UserRole ur : userRoles.findActiveAssignments(s.getUserId())) {
                if (ur.getValidTo() == null || ur.getValidTo().isAfter(last)) {
                    ur.setValidTo(last);
                    userRoles.save(ur);
                }
            }
            users.findById(s.getUserId()).ifPresent(u -> {
                if (!last.isAfter(LocalDate.now(props.zone()))) {
                    u.setStatus(User.Status.DEACTIVATED);
                    users.save(u);
                }
            });
        }
        audit.record("staff.exit_complete", "Staff", id, "Exit completed, access ends " + last);
        return detailOf(ctx, s);
    }

    /** Clearance items the current user's office must action. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myClearanceTasks() {
        AuthContext ctx = currentUser.get();
        List<Map<String, Object>> out = new ArrayList<>();
        for (ClearanceItem c : clearance.findByStatusAndOwnerRoleInOrderByCreatedAtAsc("PENDING", ctx.roleCodes())) {
            Staff s = get(c.getStaffId());
            if (!canCompleteClearance(ctx, s, c)) continue;
            out.add(Map.of("itemId", c.getId(), "staffId", s.getId(), "staffName", s.getFullName(), "kind", c.getKind(), "item", c.getItem()));
        }
        return out;
    }

    private void addClearance(Staff s, String kind, String item, String role) {
        ClearanceItem c = new ClearanceItem();
        c.setStaffId(s.getId());
        c.setKind(kind);
        c.setItem(item);
        c.setOwnerRole(role);
        clearance.save(c);
    }

    StaffSummary summary(Staff s, String deptName) {
        return new StaffSummary(s.getId(), s.getUserId(), s.getEmployeeNo(), s.getFullName(), s.getEmail(), s.getPhone(),
                s.getStaffType(), s.getDesignation(), s.getDepartmentId(), deptName, s.getStatus(), s.getJoiningDate());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
