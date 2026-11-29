package com.college.approvals;

import com.college.approvals.domain.ApprovalRequest;

import java.util.List;
import java.util.UUID;

/**
 * Resolves approvers for scopes the engine does not know natively (e.g. ADVISER: the requester's mentor).
 * Implemented by domain modules.
 */
public interface StageApproverResolver {

    String scope();

    List<UUID> approvers(ApprovalRequest request, String approverRole);
}
