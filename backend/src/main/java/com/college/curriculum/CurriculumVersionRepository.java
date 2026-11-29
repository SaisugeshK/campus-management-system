package com.college.curriculum;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CurriculumVersionRepository extends JpaRepository<CurriculumVersion, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CurriculumVersion c where c.id = :id")
    Optional<CurriculumVersion> findForUpdate(@Param("id") UUID id);

    List<CurriculumVersion> findByProgramIdOrderByVersionNoDesc(UUID programId);

    List<CurriculumVersion> findAllByOrderByProgramIdAscVersionNoDesc();

    @Query("select coalesce(max(c.versionNo), 0) from CurriculumVersion c where c.programId = :programId")
    int maxVersion(@Param("programId") UUID programId);
}
