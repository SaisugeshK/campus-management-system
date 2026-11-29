package com.college.identity.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface LoginEventRepository extends JpaRepository<LoginEvent, UUID> {

    @Query("select count(e) from LoginEvent e where lower(e.email) = lower(:email) and e.success = false and e.createdAt > :since")
    long countRecentFailures(@Param("email") String email, @Param("since") Instant since);
}
