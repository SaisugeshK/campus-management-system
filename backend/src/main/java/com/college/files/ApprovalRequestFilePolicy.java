package com.college.files;

import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.approvals.domain.ApprovalRequestRepository;
import com.college.shared.security.AuthContext;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Attachments on approval requests: the requester edits drafts; anyone who can view the request can read them. */
@Component
public class ApprovalRequestFilePolicy implements FileAccessPolicy {

    private final ApprovalRequestRepository requests;
    private final ApprovalService approvals;

    public ApprovalRequestFilePolicy(ApprovalRequestRepository requests, ApprovalService approvals) {
        this.requests = requests;
        this.approvals = approvals;
    }

    @Override
    public String entityType() {
        return ApprovalService.ENTITY;
    }

    @Override
    public boolean canAttach(AuthContext ctx, UUID entityId) {
        return requests.findById(entityId).map(r -> r.getRequesterId().equals(ctx.userId())
                && (r.getStatus() == ApprovalRequest.Status.DRAFT || r.getStatus() == ApprovalRequest.Status.RETURNED)).orElse(false);
    }

    @Override
    public boolean canRead(AuthContext ctx, UUID entityId) {
        return requests.findById(entityId).map(r -> approvals.canView(ctx, r)).orElse(false);
    }
}
