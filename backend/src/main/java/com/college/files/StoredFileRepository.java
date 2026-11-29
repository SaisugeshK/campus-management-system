package com.college.files;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface StoredFileRepository extends JpaRepository<StoredFile, UUID> {

    List<StoredFile> findByLinkedEntityTypeAndLinkedEntityIdAndDeletedAtIsNullOrderByCreatedAtAsc(String type, UUID id);
}
