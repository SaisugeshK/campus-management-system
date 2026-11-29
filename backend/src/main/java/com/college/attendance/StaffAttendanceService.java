package com.college.attendance;

import com.college.attendance.AttendanceDtos.*;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.CurrentUser;
import com.college.staff.Staff;
import com.college.staff.StaffRepository;
import com.college.staff.StaffService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Staff daily attendance. Manual entry by HR is the first implementation; biometric devices feed the same records
 * through the import adapter (rows labelled BIOMETRIC). Approved leave writes ON_LEAVE rows automatically.
 */
@Service
@Transactional
public class StaffAttendanceService {

    private final StaffAttendanceRepository repo;
    private final StaffRepository staff;
    private final StaffService staffService;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public StaffAttendanceService(StaffAttendanceRepository repo, StaffRepository staff, StaffService staffService,
                                  CurrentUser currentUser, AuditService audit, JdbcTemplate jdbc) {
        this.repo = repo;
        this.staff = staff;
        this.staffService = staffService;
        this.currentUser = currentUser;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<StaffDayRow> day(LocalDate day, UUID departmentId) {
        currentUser.require("attendance.staff_manage");
        Map<UUID, StaffAttendance> recs = new HashMap<>();
        repo.findByDay(day).forEach(r -> recs.put(r.getStaffId(), r));
        return jdbc.query("""
                select s.id, s.employee_no, s.full_name, d.name from staff s join departments d on d.id = s.department_id
                where s.status in ('ACTIVE','EXITING','ONBOARDING') and (cast(? as uuid) is null or s.department_id = ?)
                order by d.name, s.full_name
                """, (rs, i) -> {
            UUID id = (UUID) rs.getObject(1);
            StaffAttendance r = recs.get(id);
            return new StaffDayRow(id, rs.getString(2), rs.getString(3), rs.getString(4), r == null ? null : r.getStatus(),
                    r == null ? null : r.getCheckIn(), r == null ? null : r.getCheckOut(), r == null ? null : r.getSource(),
                    r == null ? null : r.getRemarks());
        }, departmentId, departmentId);
    }

    public List<StaffDayRow> mark(StaffMarkRequest req) {
        currentUser.require("attendance.staff_manage");
        if (req.day().isAfter(LocalDate.now().plusDays(1))) throw ApiException.badRequest("future_day", "Cannot record future attendance");
        for (StaffMark m : req.marks()) {
            staff.findById(m.staffId()).orElseThrow(() -> ApiException.notFound("Staff member"));
            if (m.checkIn() != null && m.checkOut() != null && m.checkOut().isBefore(m.checkIn())) {
                throw ApiException.badRequest("invalid_times", "Check-out precedes check-in");
            }
            upsert(m.staffId(), req.day(), m.status(), m.checkIn(), m.checkOut(), "MANUAL", m.remarks());
        }
        audit.record("staff_attendance.mark", "StaffAttendance", req.day(), req.marks().size() + " staff");
        return day(req.day(), null);
    }

    /** Biometric/device adapter: maps punches to PRESENT/LATE using a 09:15 grace time. */
    public ImportResult importPunches(BiometricImport req) {
        currentUser.require("attendance.staff_manage");
        int ok = 0;
        List<String> problems = new ArrayList<>();
        Map<String, UUID> byNo = new HashMap<>();
        staff.findAll().forEach(s -> byNo.put(s.getEmployeeNo(), s.getId()));
        for (BiometricRow r : req.rows()) {
            UUID id = byNo.get(r.employeeNo().trim());
            if (id == null) {
                problems.add(r.employeeNo() + ": unknown employee");
                continue;
            }
            String status = r.checkIn() != null && r.checkIn().isAfter(java.time.LocalTime.of(9, 15)) ? "LATE" : "PRESENT";
            upsert(id, r.day(), status, r.checkIn(), r.checkOut(), "BIOMETRIC", null);
            ok++;
        }
        audit.record("staff_attendance.import", "StaffAttendance", null, ok + " rows imported, " + problems.size() + " skipped");
        return new ImportResult(ok, problems.size(), problems.stream().limit(50).toList());
    }

    private void upsert(UUID staffId, LocalDate day, String status, java.time.LocalTime in, java.time.LocalTime out, String source, String remarks) {
        StaffAttendance a = repo.findByStaffIdAndDay(staffId, day).orElseGet(StaffAttendance::new);
        if ("LEAVE".equals(a.getSource()) && !"MANUAL".equals(source)) return; // device data does not override approved leave
        a.setStaffId(staffId);
        a.setDay(day);
        a.setStatus(status);
        a.setCheckIn(in);
        a.setCheckOut(out);
        a.setSource(source);
        a.setRemarks(remarks);
        a.setRecordedBy(currentUser.findId().orElse(null));
        a.setRecordedAt(Instant.now());
        repo.save(a);
    }

    @Transactional(readOnly = true)
    public List<StaffDayRow> mine(LocalDate from, LocalDate to) {
        Staff me = staffService.mine();
        return repo.findByStaffIdAndDayBetweenOrderByDay(me.getId(), from, to).stream()
                .map(r -> new StaffDayRow(me.getId(), me.getEmployeeNo(), me.getFullName(), null, r.getStatus(), r.getCheckIn(),
                        r.getCheckOut(), r.getSource(), r.getRemarks() == null ? r.getDay().toString() : r.getDay() + " · " + r.getRemarks()))
                .toList();
    }
}
