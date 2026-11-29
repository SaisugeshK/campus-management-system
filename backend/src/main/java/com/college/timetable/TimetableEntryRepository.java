package com.college.timetable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TimetableEntryRepository extends JpaRepository<TimetableEntry, UUID> {

    List<TimetableEntry> findByVersionId(UUID versionId);

    List<TimetableEntry> findByVersionIdIn(Collection<UUID> versionIds);

    @Query("""
            select e from TimetableEntry e, TimetableVersion v
            where v.id = e.versionId and v.termId = :termId and v.status = 'PUBLISHED'
              and e.dayOfWeek = :day and e.slotId = :slotId and v.id <> :excludeVersion
            """)
    List<TimetableEntry> findPublishedAt(@Param("termId") UUID termId, @Param("day") int day, @Param("slotId") UUID slotId,
                                         @Param("excludeVersion") UUID excludeVersion);
}
