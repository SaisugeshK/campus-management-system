package com.college.organization;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TermRepository extends JpaRepository<Term, UUID> {

    List<Term> findByAcademicYearIdOrderByStartDate(UUID academicYearId);

    @Query("select t from Term t where t.startDate <= :day and t.endDate >= :day order by t.startDate desc")
    List<Term> findCovering(@Param("day") LocalDate day);

    List<Term> findAllByOrderByStartDateDesc();
}
