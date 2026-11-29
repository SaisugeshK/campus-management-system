package com.college.approvals.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WorkflowTemplateRepository extends JpaRepository<WorkflowTemplate, UUID> {

    List<WorkflowTemplate> findByRequestTypeAndActiveTrue(String requestType);

    List<WorkflowTemplate> findAllByOrderByRequestTypeAscTemplateVersionDesc();
}
