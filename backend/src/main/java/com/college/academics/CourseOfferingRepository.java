package com.college.academics;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CourseOfferingRepository extends JpaRepository<CourseOffering, UUID> {

    List<CourseOffering> findByTermIdAndSectionId(UUID termId, UUID sectionId);

    List<CourseOffering> findByTermIdAndStaffId(UUID termId, UUID staffId);

    List<CourseOffering> findByTermId(UUID termId);

    List<CourseOffering> findByIdIn(Collection<UUID> ids);

    @Query("select count(o) > 0 from CourseOffering o where o.staffId = :staffId and o.subjectId = :subjectId")
    boolean hasTaught(@Param("staffId") UUID staffId, @Param("subjectId") UUID subjectId);
}
