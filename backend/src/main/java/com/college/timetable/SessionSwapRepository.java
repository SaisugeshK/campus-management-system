package com.college.timetable;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SessionSwapRepository extends JpaRepository<SessionSwap, UUID> {
    List<SessionSwap> findByRequesterStaffIdOrCounterpartStaffIdOrderByCreatedAtDesc(UUID requester, UUID counterpart);
}
