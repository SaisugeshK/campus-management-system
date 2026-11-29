package com.college.finance;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.util.UUID;
import java.util.function.BiConsumer;

/** Applies REFUND and SCHOLARSHIP approval outcomes, exactly once, inside the decision transaction. */
@Configuration
public class FinanceApprovalHandlers {

    private static ApprovalEffectHandler handler(String type, String subject, BiConsumer<UUID, String> effect) {
        return new ApprovalEffectHandler() {
            @Override
            public String requestType() {
                return type;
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
            public void onCancelled(ApprovalRequest request) {
                apply(request, "CANCELLED");
            }

            @Override
            public void onRevoked(ApprovalRequest request) {
                apply(request, "CANCELLED");
            }

            private void apply(ApprovalRequest request, String outcome) {
                if (subject.equals(request.getSubjectType()) && request.getSubjectId() != null) effect.accept(request.getSubjectId(), outcome);
            }
        };
    }

    @Bean
    ApprovalEffectHandler refundHandler(@Lazy RefundService refunds) {
        return handler(RefundService.REQUEST_TYPE, RefundService.SUBJECT, refunds::onDecision);
    }

    @Bean
    ApprovalEffectHandler scholarshipHandler(@Lazy ScholarshipService scholarships) {
        return handler(ScholarshipService.REQUEST_TYPE, ScholarshipService.SUBJECT, scholarships::onDecision);
    }
}
