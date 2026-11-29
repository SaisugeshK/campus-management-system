package com.college.appointments;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id")
    Optional<Appointment> findForUpdate(@Param("id") UUID id);

    @Query("""
            select a from Appointment a where a.hostUserId = :host and a.endAt > :from and a.startAt < :to
              and a.status in ('PENDING','ACCEPTED','RESCHEDULE_PROPOSED') order by a.startAt
            """)
    List<Appointment> findLiveOverlapping(@Param("host") UUID host, @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select a from Appointment a where (a.hostUserId in :hosts or a.requesterId = :user
              or a.id in (select p.appointmentId from AppointmentParticipant p where p.userId = :user))
              and a.startAt >= :from and a.startAt < :to order by a.startAt
            """)
    List<Appointment> findVisible(@Param("hosts") Collection<UUID> hosts, @Param("user") UUID user,
                                  @Param("from") Instant from, @Param("to") Instant to);

    List<Appointment> findBySeriesIdOrderByOccurrenceNo(UUID seriesId);

    @Modifying
    @Query("update Appointment a set a.status = 'EXPIRED' where a.status = 'PENDING' and a.reservationExpiresAt < :now")
    int expireStale(@Param("now") Instant now);

    @Query("select a from Appointment a where a.status = 'PENDING' and a.reservationExpiresAt < :now")
    List<Appointment> findStale(@Param("now") Instant now);
}
