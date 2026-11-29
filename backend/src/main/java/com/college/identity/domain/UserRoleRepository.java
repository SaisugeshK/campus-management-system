package com.college.identity.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface UserRoleRepository extends JpaRepository<UserRole, UUID> {

    @Query("select ur from UserRole ur where ur.userId = :userId and ur.revokedAt is null order by ur.validFrom")
    List<UserRole> findActiveAssignments(@Param("userId") UUID userId);

    @Query("""
            select ur from UserRole ur
            where ur.role.code = :code and ur.revokedAt is null
              and ur.validFrom <= :day and (ur.validTo is null or ur.validTo >= :day)
            """)
    List<UserRole> findEffectiveByRole(@Param("code") String code, @Param("day") LocalDate day);

    @Query("""
            select count(distinct ur.userId) from UserRole ur, User u
            where u.id = ur.userId and u.status = com.college.identity.domain.User.Status.ACTIVE
              and ur.role.code = 'SUPER_ADMIN' and ur.revokedAt is null
              and ur.validFrom <= :day and (ur.validTo is null or ur.validTo >= :day)
            """)
    long countActiveSuperAdmins(@Param("day") LocalDate day);
}
