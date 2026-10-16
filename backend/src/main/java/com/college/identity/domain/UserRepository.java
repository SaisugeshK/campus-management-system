package com.college.identity.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findByEmailIgnoreCase(@Param("email") String email);

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean existsByEmailIgnoreCase(@Param("email") String email);

    @Query("""
            select u from User u
            where (:q is null or lower(u.displayName) like :q escape '!' or lower(u.email) like :q escape '!')
              and (:status is null or u.status = :status)
            """)
    Page<User> search(@Param("q") String q, @Param("status") User.Status status, Pageable pageable);

    List<User> findByIdIn(Collection<UUID> ids);
}
