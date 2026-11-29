package com.college.staff;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface StaffQualificationRepository extends JpaRepository<StaffQualification, UUID> {
    List<StaffQualification> findByStaffIdOrderByYearCompletedDesc(UUID staffId);
}
