package com.college.timetable;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TeachingSessionRepository extends JpaRepository<TeachingSession, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TeachingSession s where s.id = :id")
    Optional<TeachingSession> findForUpdate(@Param("id") UUID id);

    @Query("""
            select s from TeachingSession s where s.assignedStaffId = :staffId and s.sessionDate between :from and :to
            order by s.sessionDate, s.startAt
            """)
    List<TeachingSession> findForStaff(@Param("staffId") UUID staffId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("""
            select s from TeachingSession s where (s.assignedStaffId = :staffId or s.scheduledStaffId = :staffId)
              and s.sessionDate between :from and :to and s.status <> 'CANCELLED'
            order by s.sessionDate, s.startAt
            """)
    List<TeachingSession> findInvolvingStaff(@Param("staffId") UUID staffId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("""
            select s from TeachingSession s where s.sectionId = :sectionId and s.sessionDate between :from and :to
            order by s.sessionDate, s.startAt
            """)
    List<TeachingSession> findForSection(@Param("sectionId") UUID sectionId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("""
            select s from TeachingSession s where s.roomId = :roomId and s.sessionDate between :from and :to and s.status <> 'CANCELLED'
            order by s.sessionDate, s.startAt
            """)
    List<TeachingSession> findForRoom(@Param("roomId") UUID roomId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Query("""
            select count(s) > 0 from TeachingSession s where s.assignedStaffId = :staffId and s.sessionDate = :date
              and s.slotId = :slotId and s.status <> 'CANCELLED' and s.id <> :exclude
            """)
    boolean staffBusy(@Param("staffId") UUID staffId, @Param("date") LocalDate date, @Param("slotId") UUID slotId,
                      @Param("exclude") UUID exclude);

    @Query("""
            select count(s) > 0 from TeachingSession s where s.roomId = :roomId and s.sessionDate = :date
              and s.slotId = :slotId and s.status <> 'CANCELLED' and s.id <> :exclude
            """)
    boolean roomBusy(@Param("roomId") UUID roomId, @Param("date") LocalDate date, @Param("slotId") UUID slotId,
                     @Param("exclude") UUID exclude);

    @Query("""
            select count(s) > 0 from TeachingSession s where s.sectionId = :sectionId and s.sessionDate = :date
              and s.slotId = :slotId and s.status <> 'CANCELLED' and s.id <> :exclude
            """)
    boolean sectionBusy(@Param("sectionId") UUID sectionId, @Param("date") LocalDate date, @Param("slotId") UUID slotId,
                        @Param("exclude") UUID exclude);

    @Query("select count(s) from TeachingSession s where s.assignedStaffId = :staffId and s.sessionDate = :date and s.status <> 'CANCELLED'")
    long countForStaffOnDate(@Param("staffId") UUID staffId, @Param("date") LocalDate date);

    @Query("""
            select s from TeachingSession s where s.offeringId = :offeringId and s.status = 'CONDUCTED'
            order by s.sessionDate, s.startAt
            """)
    List<TeachingSession> findConductedForOffering(@Param("offeringId") UUID offeringId);

    @Query("select s from TeachingSession s where s.attendanceStatus = 'SUBMITTED' and s.endAt < :cutoff")
    List<TeachingSession> findSubmittedEndedBefore(@Param("cutoff") Instant cutoff);

    List<TeachingSession> findByOfferingIdIn(Collection<UUID> offeringIds);

    List<TeachingSession> findByIdIn(Collection<UUID> ids);
}
