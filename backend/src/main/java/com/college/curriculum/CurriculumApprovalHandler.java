package com.college.curriculum;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Applies CURRICULUM approval outcomes to the curriculum version (exactly once, inside the decision transaction). */
@Component
public class CurriculumApprovalHandler implements ApprovalEffectHandler {

    private final CurriculumService curricula;

    public CurriculumApprovalHandler(@Lazy CurriculumService curricula) {
        this.curricula = curricula;
    }

    @Override
    public String requestType() {
        return CurriculumService.REQUEST_TYPE;
    }

    @Override
    public void onApproved(ApprovalRequest request) {
        apply(request, "APPROVED");
    }

    @Override
    public void onRejected(ApprovalRequest request) {
        apply(request, "REJECTED");
    }

    @Override
    public void onReturned(ApprovalRequest request) {
        apply(request, "RETURNED");
    }

    @Override
    public void onCancelled(ApprovalRequest request) {
        apply(request, "CANCELLED");
    }

    private void apply(ApprovalRequest request, String outcome) {
        if (CurriculumService.SUBJECT.equals(request.getSubjectType()) && request.getSubjectId() != null) {
            curricula.onDecision(request.getSubjectId(), outcome);
        }
    }
}
