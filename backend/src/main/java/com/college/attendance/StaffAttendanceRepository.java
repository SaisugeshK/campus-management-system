package com.college.attendance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StaffAttendanceRepository extends JpaRepository<StaffAttendance, UUID> {
    List<StaffAttendance> findByDay(LocalDate day);

    Optional<StaffAttendance> findByStaffIdAndDay(UUID staffId, LocalDate day);

    List<StaffAttendance> findByStaffIdAndDayBetweenOrderByDay(UUID staffId, LocalDate from, LocalDate to);
}
