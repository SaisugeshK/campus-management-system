package com.college.approvals;

import com.college.approvals.domain.ApprovalRequest;

/**
 * Domain hook for a request type. Called inside the decision transaction, so the domain effect, the request
 * status change, audit and outbox records commit atomically. {@link #onApproved} runs exactly once per request.
 */
public interface ApprovalEffectHandler {

    String requestType();

    default void onSubmitted(ApprovalRequest request) {
    }

    /**
     * Policy check before a decision is recorded; throw an ApiException to block it (e.g. leave that still has
     * uncovered classes). {@code completesRequest} is true when an approval would complete the whole request.
     */
    default void beforeDecision(ApprovalRequest request, String action, boolean completesRequest) {
    }

    void onApproved(ApprovalRequest request);

    default void onRejected(ApprovalRequest request) {
    }

    default void onReturned(ApprovalRequest request) {
    }

    default void onCancelled(ApprovalRequest request) {
    }

    default void onRevoked(ApprovalRequest request) {
    }
}
