package com.college.appointments;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CalendarBlockRepository extends JpaRepository<CalendarBlock, UUID> {
    @Query("select b from CalendarBlock b where b.hostUserId = :host and b.endAt > :from and b.startAt < :to order by b.startAt")
    List<CalendarBlock> findOverlapping(@Param("host") UUID host, @Param("from") Instant from, @Param("to") Instant to);
}
