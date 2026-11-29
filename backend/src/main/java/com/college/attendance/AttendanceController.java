package com.college.attendance;

import com.college.attendance.AttendanceDtos.*;
import com.college.timetable.TimetableDtos.SessionView;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/attendance")
public class AttendanceController {

    private final AttendanceService attendance;
    private final StaffAttendanceService staffAttendance;

    public AttendanceController(AttendanceService attendance, StaffAttendanceService staffAttendance) {
        this.attendance = attendance;
        this.staffAttendance = staffAttendance;
    }

    @GetMapping("/pending")
    public List<SessionView> pending() {
        return attendance.pending();
    }

    @GetMapping("/sessions/{id}")
    public Sheet sheet(@PathVariable UUID id) {
        return attendance.sheet(id);
    }

    @PostMapping("/sessions/{id}")
    public Sheet submit(@PathVariable UUID id, @Valid @RequestBody SubmitRequest body) {
        return attendance.submit(id, body);
    }

    @PostMapping("/corrections")
    @ResponseStatus(HttpStatus.CREATED)
    public CorrectionView requestCorrection(@Valid @RequestBody CorrectionRequest body) {
        return attendance.requestCorrection(body);
    }

    @GetMapping("/corrections/mine")
    public List<CorrectionView> myCorrections() {
        return attendance.myCorrections();
    }

    @GetMapping("/students/{id}")
    public StudentSummary student(@PathVariable UUID id) {
        return attendance.studentSummary(id);
    }

    @GetMapping("/offerings/{id}")
    public OfferingReport offering(@PathVariable UUID id) {
        return attendance.offeringReport(id);
    }

    @GetMapping("/staff")
    public List<StaffDayRow> staffDay(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                                      @RequestParam(required = false) UUID departmentId) {
        return staffAttendance.day(day, departmentId);
    }

    @PostMapping("/staff")
    public List<StaffDayRow> markStaff(@Valid @RequestBody StaffMarkRequest body) {
        return staffAttendance.mark(body);
    }

    @PostMapping("/staff/import")
    public ImportResult importPunches(@Valid @RequestBody BiometricImport body) {
        return staffAttendance.importPunches(body);
    }

    @GetMapping("/staff/me")
    public List<StaffDayRow> myStaffAttendance(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return staffAttendance.mine(from, to);
    }
}
