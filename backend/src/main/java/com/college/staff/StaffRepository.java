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

    /** Active teaching staff who can sign in (substitutes must be able to acknowledge an offer). */
    @Query("select s from Staff s where s.departmentId = :dept and s.staffType = 'TEACHING' and s.status = 'ACTIVE'"
            + " and exists (select 1 from User u where u.id = s.userId and u.status = com.college.identity.domain.User.Status.ACTIVE) order by s.fullName")
    List<Staff> findActiveTeachingInDepartment(@Param("dept") UUID dept);

    @Query("select s from Staff s where s.staffType = 'TEACHING' and s.status = 'ACTIVE'"
            + " and exists (select 1 from User u where u.id = s.userId and u.status = com.college.identity.domain.User.Status.ACTIVE) order by s.fullName")
    List<Staff> findActiveTeaching();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Staff s where s.id = :id")
    Optional<Staff> findForUpdate(@Param("id") UUID id);
}
