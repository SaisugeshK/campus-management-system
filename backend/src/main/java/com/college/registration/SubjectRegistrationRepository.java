package com.college.registration;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SubjectRegistrationRepository extends JpaRepository<SubjectRegistration, UUID> {

    @Query("select r from SubjectRegistration r where r.studentId = :student and r.termId = :term and r.status not in ('DROPPED','REJECTED')")
    List<SubjectRegistration> findLive(@Param("student") UUID studentId, @Param("term") UUID termId);

    @Query("select count(r) from SubjectRegistration r where r.offeringId = :offering and r.status in ('SELECTED','SUBMITTED','APPROVED')")
    long countLiveForOffering(@Param("offering") UUID offeringId);
}
