package com.college.organization;

import com.college.organization.OrganizationDtos.*;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class OrganizationController {

    private final OrganizationService org;
    private final CurrentUser currentUser;

    private final Lookups lookups;

    public OrganizationController(OrganizationService org, CurrentUser currentUser, Lookups lookups) {
        this.org = org;
        this.currentUser = currentUser;
        this.lookups = lookups;
    }

    @GetMapping("/college")
    public CollegeView college() {
        currentUser.get();
        return CollegeView.of(org.college());
    }

    @PutMapping("/college")
    public CollegeView updateCollege(@Valid @RequestBody CollegeUpdate body) {
        return org.updateCollege(body);
    }

    @GetMapping("/college/campuses")
    public List<CampusView> campuses() {
        currentUser.get();
        return org.campuses();
    }

    @PostMapping("/college/campuses")
    @ResponseStatus(HttpStatus.CREATED)
    public CampusView createCampus(@Valid @RequestBody CampusRequest body) {
        return org.saveCampus(null, body);
    }

    @PutMapping("/college/campuses/{id}")
    public CampusView updateCampus(@PathVariable UUID id, @Valid @RequestBody CampusRequest body) {
        return org.saveCampus(id, body);
    }

    @GetMapping("/departments")
    public List<DepartmentView> departments() {
        currentUser.get();
        return org.departments();
    }

    @PostMapping("/departments")
    @ResponseStatus(HttpStatus.CREATED)
    public DepartmentView createDepartment(@Valid @RequestBody DepartmentRequest body) {
        return org.saveDepartment(null, body);
    }

    @PutMapping("/departments/{id}")
    public DepartmentView updateDepartment(@PathVariable UUID id, @Valid @RequestBody DepartmentRequest body) {
        return org.saveDepartment(id, body);
    }

    @GetMapping("/college/academic-years")
    public List<AcademicYearView> academicYears() {
        currentUser.get();
        return org.academicYears();
    }

    @PostMapping("/college/academic-years")
    @ResponseStatus(HttpStatus.CREATED)
    public AcademicYearView createYear(@Valid @RequestBody AcademicYearRequest body) {
        return org.saveAcademicYear(null, body);
    }

    @PutMapping("/college/academic-years/{id}")
    public AcademicYearView updateYear(@PathVariable UUID id, @Valid @RequestBody AcademicYearRequest body) {
        return org.saveAcademicYear(id, body);
    }

    @GetMapping("/college/terms")
    public List<TermView> terms(@RequestParam(required = false) UUID academicYearId) {
        currentUser.get();
        return org.terms(academicYearId);
    }

    @PostMapping("/college/terms")
    @ResponseStatus(HttpStatus.CREATED)
    public TermView createTerm(@Valid @RequestBody TermRequest body) {
        return org.saveTerm(null, body);
    }

    @PutMapping("/college/terms/{id}")
    public TermView updateTerm(@PathVariable UUID id, @Valid @RequestBody TermRequest body) {
        return org.saveTerm(id, body);
    }

    @GetMapping("/college/programs")
    public List<ProgramView> programs(@RequestParam(required = false) UUID departmentId) {
        currentUser.get();
        return org.programs(departmentId);
    }

    @PostMapping("/college/programs")
    @ResponseStatus(HttpStatus.CREATED)
    public ProgramView createProgram(@Valid @RequestBody ProgramRequest body) {
        return org.saveProgram(null, body);
    }

    @PutMapping("/college/programs/{id}")
    public ProgramView updateProgram(@PathVariable UUID id, @Valid @RequestBody ProgramRequest body) {
        return org.saveProgram(id, body);
    }

    @GetMapping("/college/batches")
    public List<BatchView> batches(@RequestParam(required = false) UUID programId) {
        currentUser.get();
        List<BatchView> list = org.batches(programId);
        java.util.Map<UUID, String> labels = lookups.batches(list.stream().map(BatchView::id).toList());
        return list.stream().map(v -> v.withLabel(labels.get(v.id()))).toList();
    }

    @PostMapping("/college/batches")
    @ResponseStatus(HttpStatus.CREATED)
    public BatchView createBatch(@Valid @RequestBody BatchRequest body) {
        return org.saveBatch(null, body);
    }

    @PutMapping("/college/batches/{id}")
    public BatchView updateBatch(@PathVariable UUID id, @Valid @RequestBody BatchRequest body) {
        return org.saveBatch(id, body);
    }

    @GetMapping("/college/sections")
    public List<SectionView> sections(@RequestParam(required = false) UUID batchId) {
        currentUser.get();
        List<SectionView> list = org.sections(batchId);
        java.util.Map<UUID, String> labels = lookups.sections(list.stream().map(SectionView::id).toList());
        return list.stream().map(v -> v.withLabel(labels.get(v.id())))
                .sorted(java.util.Comparator.comparing(v -> v.label() == null ? v.name() : v.label())).toList();
    }

    @PostMapping("/college/sections")
    @ResponseStatus(HttpStatus.CREATED)
    public SectionView createSection(@Valid @RequestBody SectionRequest body) {
        return org.saveSection(null, body);
    }

    @PutMapping("/college/sections/{id}")
    public SectionView updateSection(@PathVariable UUID id, @Valid @RequestBody SectionRequest body) {
        return org.saveSection(id, body);
    }

    @GetMapping("/college/rooms")
    public List<RoomView> rooms(@RequestParam(defaultValue = "false") boolean bookable) {
        currentUser.get();
        return org.rooms(bookable);
    }

    @PostMapping("/college/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    public RoomView createRoom(@Valid @RequestBody RoomRequest body) {
        return org.saveRoom(null, body);
    }

    @PutMapping("/college/rooms/{id}")
    public RoomView updateRoom(@PathVariable UUID id, @Valid @RequestBody RoomRequest body) {
        return org.saveRoom(id, body);
    }

    @GetMapping("/college/calendar")
    public List<CalendarDayView> calendar(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        currentUser.get();
        return org.calendar(from, to);
    }

    @PostMapping("/college/calendar")
    @ResponseStatus(HttpStatus.CREATED)
    public CalendarDayView addCalendarDay(@Valid @RequestBody CalendarDayRequest body) {
        return org.addCalendarDay(body);
    }

    @DeleteMapping("/college/calendar/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCalendarDay(@PathVariable UUID id) {
        org.deleteCalendarDay(id);
    }
}
