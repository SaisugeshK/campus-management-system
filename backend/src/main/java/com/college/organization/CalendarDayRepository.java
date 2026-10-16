package com.college.organization;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CalendarDayRepository extends JpaRepository<CalendarDay, UUID> {

    List<CalendarDay> findByDayBetweenOrderByDay(LocalDate from, LocalDate to);

    @Query("select count(c) > 0 from CalendarDay c where c.day = :day and c.dayType = 'HOLIDAY' and (c.campusId is null or c.campusId = :campusId)")
    boolean isHoliday(@Param("day") LocalDate day, @Param("campusId") UUID campusId);
}
