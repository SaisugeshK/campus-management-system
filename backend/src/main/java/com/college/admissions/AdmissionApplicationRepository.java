package com.college.admissions;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdmissionApplicationRepository extends JpaRepository<AdmissionApplication, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AdmissionApplication a where a.id = :id")
    Optional<AdmissionApplication> findForUpdate(@Param("id") UUID id);

    Optional<AdmissionApplication> findByApplicationNo(String applicationNo);

    Optional<AdmissionApplication> findByOfferTokenHash(String hash);

    @Query("""
            select a from AdmissionApplication a
            where (:status is null or a.status = :status)
              and (:programId is null or a.programId = :programId)
              and (:q is null or lower(a.applicantName) like :q escape '!' or lower(a.email) like :q escape '!'
                   or lower(a.applicationNo) like :q escape '!')
            """)
    Page<AdmissionApplication> search(@Param("status") String status, @Param("programId") UUID programId,
                                      @Param("q") String q, Pageable pageable);

    @Query("select a from AdmissionApplication a where a.status = 'ACCEPTED' and a.offerExpiresAt < :now")
    List<AdmissionApplication> findExpiredOffers(@Param("now") Instant now);
}
