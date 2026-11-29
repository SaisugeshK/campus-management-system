package com.college.staff;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StaffRepository extends JpaRepository<Staff, UUID> {

    Optional<Staff> findByUserId(UUID userId);

    List<Staff> findByIdIn(Collection<UUID> ids);

    @Query("select s from Staff s where s.departmentId = :dept and s.staffType = 'TEACHING' and s.status = 'ACTIVE' order by s.fullName")
    List<Staff> findActiveTeachingInDepartment(@Param("dept") UUID dept);

    @Query("select s from Staff s where s.staffType = 'TEACHING' and s.status = 'ACTIVE' order by s.fullName")
    List<Staff> findActiveTeaching();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Staff s where s.id = :id")
    Optional<Staff> findForUpdate(@Param("id") UUID id);
}
