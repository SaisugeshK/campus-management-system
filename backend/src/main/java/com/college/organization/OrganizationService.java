package com.college.organization;

import com.college.organization.OrganizationDtos.*;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** College structure. Reading is open to signed-in users; changes need {@code college.manage}. */
@Service
@Transactional
public class OrganizationService {

    private static final String MANAGE = "college.manage";

    private final CollegeRepository colleges;
    private final CampusRepository campuses;
    private final DepartmentRepository departments;
    private final AcademicYearRepository years;
    private final TermRepository terms;
    private final ProgramRepository programs;
    private final BatchRepository batches;
    private final SectionRepository sections;
    private final RoomRepository rooms;
    private final CalendarDayRepository calendar;
    private final CurrentUser currentUser;
    private final AuditService audit;

    public OrganizationService(CollegeRepository colleges, CampusRepository campuses, DepartmentRepository departments,
                               AcademicYearRepository years, TermRepository terms, ProgramRepository programs,
                               BatchRepository batches, SectionRepository sections, RoomRepository rooms,
                               CalendarDayRepository calendar, CurrentUser currentUser, AuditService audit) {
        this.colleges = colleges;
        this.campuses = campuses;
        this.departments = departments;
        this.years = years;
        this.terms = terms;
        this.programs = programs;
        this.batches = batches;
        this.sections = sections;
        this.rooms = rooms;
        this.calendar = calendar;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ college

    @Transactional(readOnly = true)
    public College college() {
        return colleges.findFirstByOrderByCreatedAtAsc().orElseThrow(() -> ApiException.notFound("College"));
    }

    public CollegeView updateCollege(CollegeUpdate req) {
        currentUser.require(MANAGE);
        College c = college();
        try {
            java.time.ZoneId.of(req.timezone());
        } catch (Exception e) {
            throw ApiException.badRequest("invalid_timezone", "Unknown timezone " + req.timezone());
        }
        c.setName(req.name());
        c.setTimezone(req.timezone());
        c.setCurrency(req.currency());
        c.setAddress(req.address());
        c.setEmail(req.email());
        c.setPhone(req.phone());
        audit.record("college.update", "College", c.getId(), "College profile updated");
        return CollegeView.of(colleges.save(c));
    }

    // ------------------------------------------------------------------ campuses

    @Transactional(readOnly = true)
    public List<CampusView> campuses() {
        return campuses.findByCollegeIdOrderByName(college().getId()).stream().map(CampusView::of).toList();
    }

    public CampusView saveCampus(UUID id, CampusRequest req) {
        currentUser.require(MANAGE);
        Campus c = id == null ? new Campus() : campuses.findById(id).orElseThrow(() -> ApiException.notFound("Campus"));
        if (id == null) c.setCollegeId(college().getId());
        c.setCode(req.code().trim().toUpperCase());
        c.setName(req.name().trim());
        c.setAddress(req.address());
        if (req.active() != null) c.setActive(req.active());
        c = campuses.save(c);
        audit.record(id == null ? "campus.create" : "campus.update", "Campus", c.getId(), c.getName());
        return CampusView.of(c);
    }

    // ------------------------------------------------------------------ departments

    @Transactional(readOnly = true)
    public List<DepartmentView> departments() {
        return departments.findAllByOrderByName().stream().map(DepartmentView::of).toList();
    }

    @Transactional(readOnly = true)
    public Department department(UUID id) {
        return departments.findById(id).orElseThrow(() -> ApiException.notFound("Department"));
    }

    public DepartmentView saveDepartment(UUID id, DepartmentRequest req) {
        currentUser.require(MANAGE);
        Department d = id == null ? new Department() : department(id);
        if (id == null) d.setCollegeId(college().getId());
        if (req.campusId() != null) campuses.findById(req.campusId()).orElseThrow(() -> ApiException.notFound("Campus"));
        d.setCode(req.code().trim().toUpperCase());
        d.setName(req.name().trim());
        d.setKind(req.kind() == null ? "ACADEMIC" : req.kind());
        d.setCampusId(req.campusId());
        if (req.active() != null) d.setActive(req.active());
        d = departments.save(d);
        audit.record(id == null ? "department.create" : "department.update", "Department", d.getId(), d.getName());
        return DepartmentView.of(d);
    }

    // ------------------------------------------------------------------ academic years and terms

    @Transactional(readOnly = true)
    public List<AcademicYearView> academicYears() {
        return years.findAllByOrderByStartDateDesc().stream().map(AcademicYearView::of).toList();
    }

    public AcademicYearView saveAcademicYear(UUID id, AcademicYearRequest req) {
        currentUser.require(MANAGE);
        if (!req.endDate().isAfter(req.startDate())) throw ApiException.badRequest("invalid_dates", "End date must be after start date");
        AcademicYear y = id == null ? new AcademicYear() : years.findById(id).orElseThrow(() -> ApiException.notFound("Academic year"));
        if (Boolean.TRUE.equals(req.current())) {
            years.findByCurrentTrue().filter(other -> !other.getId().equals(y.getId())).ifPresent(other -> {
                other.setCurrent(false);
                years.saveAndFlush(other);
            });
            y.setCurrent(true);
        } else if (req.current() != null) {
            y.setCurrent(false);
        }
        y.setName(req.name().trim());
        y.setStartDate(req.startDate());
        y.setEndDate(req.endDate());
        AcademicYear saved = years.save(y);
        audit.record(id == null ? "academic_year.create" : "academic_year.update", "AcademicYear", saved.getId(), saved.getName());
        return AcademicYearView.of(saved);
    }

    @Transactional(readOnly = true)
    public List<TermView> terms(UUID academicYearId) {
        List<Term> list = academicYearId == null ? terms.findAllByOrderByStartDateDesc()
                : terms.findByAcademicYearIdOrderByStartDate(academicYearId);
        return list.stream().map(TermView::of).toList();
    }

    @Transactional(readOnly = true)
    public Term currentTerm(LocalDate day) {
        return terms.findCovering(day).stream().findFirst()
                .orElseThrow(() -> ApiException.rule("no_active_term", "No academic term covers " + day));
    }

    public TermView saveTerm(UUID id, TermRequest req) {
        currentUser.require(MANAGE);
        AcademicYear y = years.findById(req.academicYearId()).orElseThrow(() -> ApiException.notFound("Academic year"));
        if (!req.endDate().isAfter(req.startDate())) throw ApiException.badRequest("invalid_dates", "End date must be after start date");
        if (req.startDate().isBefore(y.getStartDate()) || req.endDate().isAfter(y.getEndDate())) {
            throw ApiException.badRequest("outside_year", "Term must fall within its academic year");
        }
        Term t = id == null ? new Term() : terms.findById(id).orElseThrow(() -> ApiException.notFound("Term"));
        t.setAcademicYearId(y.getId());
        t.setName(req.name().trim());
        t.setTermType(req.termType() == null ? "ODD" : req.termType());
        t.setStartDate(req.startDate());
        t.setEndDate(req.endDate());
        if (req.status() != null) t.setStatus(req.status());
        t = terms.save(t);
        audit.record(id == null ? "term.create" : "term.update", "Term", t.getId(), t.getName());
        return TermView.of(t);
    }

    // ------------------------------------------------------------------ programs, batches, sections

    @Transactional(readOnly = true)
    public List<ProgramView> programs(UUID departmentId) {
        List<Program> list = departmentId == null ? programs.findAllByOrderByName() : programs.findByDepartmentIdOrderByName(departmentId);
        return list.stream().map(ProgramView::of).toList();
    }

    @Transactional(readOnly = true)
    public Program program(UUID id) {
        return programs.findById(id).orElseThrow(() -> ApiException.notFound("Program"));
    }

    public ProgramView saveProgram(UUID id, ProgramRequest req) {
        currentUser.require(MANAGE);
        department(req.departmentId());
        Program p = id == null ? new Program() : program(id);
        p.setDepartmentId(req.departmentId());
        p.setCode(req.code().trim().toUpperCase());
        p.setName(req.name().trim());
        p.setLevel(req.level() == null ? "UG" : req.level());
        p.setDurationTerms(req.durationTerms());
        p.setTotalCredits(req.totalCredits());
        if (req.active() != null) p.setActive(req.active());
        p = programs.save(p);
        audit.record(id == null ? "program.create" : "program.update", "Program", p.getId(), p.getName());
        return ProgramView.of(p);
    }

    @Transactional(readOnly = true)
    public List<BatchView> batches(UUID programId) {
        List<Batch> list = programId == null ? batches.findAllByOrderByStartYearDescNameAsc() : batches.findByProgramIdOrderByStartYearDesc(programId);
        return list.stream().map(BatchView::of).toList();
    }

    @Transactional(readOnly = true)
    public Batch batch(UUID id) {
        return batches.findById(id).orElseThrow(() -> ApiException.notFound("Batch"));
    }

    public BatchView saveBatch(UUID id, BatchRequest req) {
        currentUser.require(MANAGE);
        Program p = program(req.programId());
        if (req.endYear() < req.startYear()) throw ApiException.badRequest("invalid_years", "End year must not precede start year");
        Batch b = id == null ? new Batch() : batch(id);
        b.setProgramId(p.getId());
        b.setName(req.name().trim());
        b.setStartYear(req.startYear());
        b.setEndYear(req.endYear());
        if (req.currentTermNo() != null) {
            if (req.currentTermNo() > p.getDurationTerms()) throw ApiException.badRequest("invalid_term", "Term exceeds program duration");
            b.setCurrentTermNo(req.currentTermNo());
        }
        if (req.status() != null) b.setStatus(req.status());
        b = batches.save(b);
        audit.record(id == null ? "batch.create" : "batch.update", "Batch", b.getId(), b.getName());
        return BatchView.of(b);
    }

    @Transactional(readOnly = true)
    public List<SectionView> sections(UUID batchId) {
        List<Section> list = batchId == null ? sections.findAll() : sections.findByBatchIdOrderByName(batchId);
        return list.stream().map(SectionView::of).toList();
    }

    @Transactional(readOnly = true)
    public Section section(UUID id) {
        return sections.findById(id).orElseThrow(() -> ApiException.notFound("Section"));
    }

    public SectionView saveSection(UUID id, SectionRequest req) {
        currentUser.require(MANAGE);
        batch(req.batchId());
        Section s = id == null ? new Section() : section(id);
        s.setBatchId(req.batchId());
        s.setName(req.name().trim().toUpperCase());
        s.setCapacity(req.capacity());
        s = sections.save(s);
        audit.record(id == null ? "section.create" : "section.update", "Section", s.getId(), s.getName());
        return SectionView.of(s);
    }

    /** Department that owns a section (section → batch → program → department). */
    @Transactional(readOnly = true)
    public UUID departmentOfSection(UUID sectionId) {
        return program(batch(section(sectionId).getBatchId()).getProgramId()).getDepartmentId();
    }

    // ------------------------------------------------------------------ rooms and calendar

    @Transactional(readOnly = true)
    public List<RoomView> rooms(boolean bookableOnly) {
        return (bookableOnly ? rooms.findByBookableTrueAndActiveTrueOrderByCode() : rooms.findAllByOrderByCode())
                .stream().map(RoomView::of).toList();
    }

    @Transactional(readOnly = true)
    public Room room(UUID id) {
        return rooms.findById(id).orElseThrow(() -> ApiException.notFound("Room"));
    }

    public RoomView saveRoom(UUID id, RoomRequest req) {
        currentUser.require(MANAGE);
        campuses.findById(req.campusId()).orElseThrow(() -> ApiException.notFound("Campus"));
        Room r = id == null ? new Room() : room(id);
        r.setCampusId(req.campusId());
        r.setCode(req.code().trim().toUpperCase());
        r.setName(req.name().trim());
        r.setRoomType(req.roomType() == null ? "CLASSROOM" : req.roomType());
        r.setCapacity(req.capacity());
        if (req.bookable() != null) r.setBookable(req.bookable());
        if (req.active() != null) r.setActive(req.active());
        r = rooms.save(r);
        audit.record(id == null ? "room.create" : "room.update", "Room", r.getId(), r.getCode());
        return RoomView.of(r);
    }

    @Transactional(readOnly = true)
    public List<CalendarDayView> calendar(LocalDate from, LocalDate to) {
        if (to.isBefore(from) || from.plusDays(400).isBefore(to)) {
            throw ApiException.badRequest("invalid_range", "Range must be ascending and at most 400 days");
        }
        return calendar.findByDayBetweenOrderByDay(from, to).stream().map(CalendarDayView::of).toList();
    }

    public CalendarDayView addCalendarDay(CalendarDayRequest req) {
        currentUser.require(MANAGE);
        CalendarDay c = new CalendarDay();
        c.setDay(req.day());
        c.setDayType(req.dayType());
        c.setTitle(req.title().trim());
        c.setCampusId(req.campusId());
        c = calendar.save(c);
        audit.record("calendar.add", "CalendarDay", c.getId(), c.getDay() + " " + c.getTitle());
        return CalendarDayView.of(c);
    }

    public void deleteCalendarDay(UUID id) {
        currentUser.require(MANAGE);
        CalendarDay c = calendar.findById(id).orElseThrow(() -> ApiException.notFound("Calendar entry"));
        calendar.delete(c);
        audit.record("calendar.delete", "CalendarDay", id, c.getDay() + " " + c.getTitle());
    }

    @Transactional(readOnly = true)
    public boolean isHoliday(LocalDate day) {
        return calendar.isHoliday(day, null);
    }
}
