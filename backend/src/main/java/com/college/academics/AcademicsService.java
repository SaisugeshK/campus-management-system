package com.college.academics;

import com.college.academics.AcademicsDtos.*;
import com.college.organization.OrganizationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.staff.Staff;
import com.college.staff.StaffRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Subjects and faculty allocation (course offerings). Department-scoped: HODs manage their own department. */
@Service
@Transactional
public class AcademicsService {

    private final SubjectRepository subjects;
    private final CourseOfferingRepository offerings;
    private final StaffRepository staff;
    private final OrganizationService org;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;

    public AcademicsService(SubjectRepository subjects, CourseOfferingRepository offerings, StaffRepository staff,
                            OrganizationService org, CurrentUser currentUser, AuditService audit, Lookups lookups, JdbcTemplate jdbc) {
        this.subjects = subjects;
        this.offerings = offerings;
        this.staff = staff;
        this.org = org;
        this.currentUser = currentUser;
        this.audit = audit;
        this.lookups = lookups;
        this.jdbc = jdbc;
    }

    private AuthContext requireManage(UUID departmentId) {
        AuthContext ctx = currentUser.get();
        if (!ctx.hasInDepartment("timetable.manage", departmentId) && !ctx.hasCollegeWide("college.manage")) {
            throw ApiException.forbidden("Only the department's timetable managers can change this");
        }
        return ctx;
    }

    // ------------------------------------------------------------------ subjects

    @Transactional(readOnly = true)
    public List<SubjectView> subjects(UUID departmentId) {
        currentUser.get();
        List<Subject> list = departmentId == null ? subjects.findAllByOrderByCode() : subjects.findByDepartmentIdOrderByCode(departmentId);
        Map<UUID, String> depts = lookups.departments(list.stream().map(Subject::getDepartmentId).toList());
        return list.stream().map(s -> view(s, depts.get(s.getDepartmentId()))).toList();
    }

    public SubjectView saveSubject(UUID id, SubjectRequest req) {
        requireManage(req.departmentId());
        Subject s = id == null ? new Subject() : subject(id);
        if (id != null) requireManage(s.getDepartmentId());
        s.setDepartmentId(req.departmentId());
        s.setCode(req.code().trim().toUpperCase());
        s.setName(req.name().trim());
        s.setCredits(req.credits());
        s.setSubjectType(req.subjectType());
        s.setWeeklyHours(req.weeklyHours());
        if (req.active() != null) s.setActive(req.active());
        s = subjects.save(s);
        audit.record(id == null ? "subject.create" : "subject.update", "Subject", s.getId(), s.getCode());
        return view(s, lookups.departments(List.of(s.getDepartmentId())).get(s.getDepartmentId()));
    }

    @Transactional(readOnly = true)
    public Subject subject(UUID id) {
        return subjects.findById(id).orElseThrow(() -> ApiException.notFound("Subject"));
    }

    // ------------------------------------------------------------------ offerings (faculty allocation)

    @Transactional(readOnly = true)
    public List<OfferingView> offerings(UUID termId, UUID sectionId, UUID staffId) {
        currentUser.get();
        List<CourseOffering> list;
        if (sectionId != null && termId != null) list = offerings.findByTermIdAndSectionId(termId, sectionId);
        else if (staffId != null && termId != null) list = offerings.findByTermIdAndStaffId(termId, staffId);
        else if (termId != null) list = offerings.findByTermId(termId);
        else throw ApiException.badRequest("term_required", "Specify a term");
        return views(list.stream().filter(o -> sectionId == null || o.getSectionId().equals(sectionId))
                .filter(o -> staffId == null || o.getStaffId().equals(staffId)).toList());
    }

    public List<OfferingView> views(List<CourseOffering> list) {
        Map<UUID, String> sections = lookups.sections(list.stream().map(CourseOffering::getSectionId).toList());
        Map<UUID, String> staffNames = lookups.staff(list.stream().map(CourseOffering::getStaffId).toList());
        Map<UUID, Subject> subs = new java.util.HashMap<>();
        subjects.findByIdIn(list.stream().map(CourseOffering::getSubjectId).toList()).forEach(s -> subs.put(s.getId(), s));
        Map<UUID, String> terms = new java.util.HashMap<>();
        jdbc.query("select id, name from terms", rs -> {
            terms.put((UUID) rs.getObject(1), rs.getString(2));
        });
        return list.stream().map(o -> {
            Subject s = subs.get(o.getSubjectId());
            return new OfferingView(o.getId(), o.getTermId(), terms.get(o.getTermId()), o.getSubjectId(), s.getCode(), s.getName(),
                    s.getWeeklyHours(), o.getSectionId(), sections.get(o.getSectionId()), o.getStaffId(), staffNames.get(o.getStaffId()),
                    o.isElective(), o.getStatus(), o.getVersion());
        }).sorted(java.util.Comparator.comparing(OfferingView::sectionName, java.util.Comparator.nullsLast(String::compareTo))
                .thenComparing(OfferingView::subjectCode)).toList();
    }

    public OfferingView saveOffering(UUID id, OfferingRequest req) {
        UUID dept = org.departmentOfSection(req.sectionId());
        AuthContext ctx = requireManage(dept);
        Subject subject = subject(req.subjectId());
        Staff teacher = staff.findForUpdate(req.staffId()).orElseThrow(() -> ApiException.notFound("Staff member"));
        if (!"TEACHING".equals(teacher.getStaffType()) || !List.of("ACTIVE", "ONBOARDING").contains(teacher.getStatus())) {
            throw ApiException.rule("not_teaching_staff", "Only active teaching staff can be allocated classes");
        }
        CourseOffering o = id == null ? new CourseOffering() : offerings.findById(id).orElseThrow(() -> ApiException.notFound("Offering"));
        int existing = offerings.findByTermIdAndStaffId(req.termId(), teacher.getId()).stream()
                .filter(x -> !x.getId().equals(o.getId()))
                .mapToInt(x -> subject(x.getSubjectId()).getWeeklyHours()).sum();
        int total = existing + subject.getWeeklyHours();
        if (total > teacher.getMaxWeeklyHours()) {
            if (!Boolean.TRUE.equals(req.allowOverload()) || req.overloadReason() == null || req.overloadReason().isBlank()) {
                throw ApiException.rule("workload_exceeded", teacher.getFullName() + " would teach " + total + " h/week (limit "
                        + teacher.getMaxWeeklyHours() + "). Confirm the overload with a reason to proceed.");
            }
            audit.record("offering.overload", "Staff", teacher.getId(), total + " h/week: " + req.overloadReason());
        }
        UUID previousStaff = o.getStaffId();
        o.setTermId(req.termId());
        o.setSubjectId(subject.getId());
        o.setSectionId(req.sectionId());
        o.setStaffId(teacher.getId());
        o.setElective(Boolean.TRUE.equals(req.elective()) || "ELECTIVE".equals(subject.getSubjectType()));
        CourseOffering saved;
        try {
            saved = offerings.saveAndFlush(o);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw ApiException.conflict("duplicate_offering", "This subject is already offered to the section in this term");
        }
        if (previousStaff != null && !previousStaff.equals(teacher.getId())) {
            // Reallocation: future scheduled sessions follow the new teacher (substitutions are left untouched).
            jdbc.update("""
                    update teaching_sessions set scheduled_staff_id = ?, assigned_staff_id = ?, updated_at = now(), version = version + 1
                    where offering_id = ? and session_date >= current_date and status = 'SCHEDULED' and assigned_staff_id = scheduled_staff_id
                    """, teacher.getId(), teacher.getId(), saved.getId());
            jdbc.update("update timetable_entries set staff_id = ? where offering_id = ?", teacher.getId(), saved.getId());
        }
        audit.record(id == null ? "offering.create" : "offering.update", "CourseOffering", saved.getId(),
                subject.getCode() + " → " + teacher.getFullName(), Map.of("actor", ctx.userId()));
        return views(List.of(saved)).get(0);
    }

    private static SubjectView view(Subject s, String dept) {
        return new SubjectView(s.getId(), s.getDepartmentId(), dept, s.getCode(), s.getName(), s.getCredits(), s.getSubjectType(),
                s.getWeeklyHours(), s.isActive(), s.getVersion());
    }
}
