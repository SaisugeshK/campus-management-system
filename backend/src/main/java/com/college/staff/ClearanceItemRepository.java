package com.college.staff;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ClearanceItemRepository extends JpaRepository<ClearanceItem, UUID> {
    List<ClearanceItem> findByStaffIdAndKindOrderByCreatedAtAsc(UUID staffId, String kind);

    List<ClearanceItem> findByStatusAndOwnerRoleInOrderByCreatedAtAsc(String status, Collection<String> roles);
}
