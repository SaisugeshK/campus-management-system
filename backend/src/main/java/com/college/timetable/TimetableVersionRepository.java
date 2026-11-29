package com.college.timetable;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TimetableVersionRepository extends JpaRepository<TimetableVersion, UUID> {
    List<TimetableVersion> findByTermIdAndSectionIdOrderByVersionNoDesc(UUID termId, UUID sectionId);

    Optional<TimetableVersion> findByTermIdAndSectionIdAndStatus(UUID termId, UUID sectionId, String status);

    List<TimetableVersion> findByTermIdAndStatus(UUID termId, String status);
}
