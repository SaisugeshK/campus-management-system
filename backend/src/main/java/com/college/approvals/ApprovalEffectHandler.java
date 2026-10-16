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
