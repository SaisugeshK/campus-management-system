package com.college.leave;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/** Connects the LEAVE, LEAVE_STAFF and STUDENT_LEAVE approval types to the leave module. */
@Configuration
public class LeaveApprovalHandlers {

    static ApprovalEffectHandler handler(String type, LeaveService leave) {
        return new ApprovalEffectHandler() {
            @Override
            public String requestType() {
                return type;
            }

            @Override
            public void beforeDecision(ApprovalRequest request, String action, boolean completesRequest) {
                if ("APPROVE".equals(action) && completesRequest) leave.beforeFinalApproval(request);
            }

            @Override
            public void onApproved(ApprovalRequest request) {
                leave.onApproved(request);
            }

            @Override
            public void onRejected(ApprovalRequest request) {
                leave.onClosedWithoutApproval(request, "REJECTED");
            }

            @Override
            public void onReturned(ApprovalRequest request) {
                leave.onClosedWithoutApproval(request, "RETURNED");
            }

            @Override
            public void onCancelled(ApprovalRequest request) {
                leave.onClosedWithoutApproval(request, "CANCELLED");
            }

            @Override
            public void onRevoked(ApprovalRequest request) {
                leave.onRevoked(request);
            }
        };
    }

    @Bean
    ApprovalEffectHandler facultyLeaveHandler(@Lazy LeaveService leave) {
        return handler("LEAVE", leave);
    }

    @Bean
    ApprovalEffectHandler staffLeaveHandler(@Lazy LeaveService leave) {
        return handler("LEAVE_STAFF", leave);
    }

    @Bean
    ApprovalEffectHandler studentLeaveHandler(@Lazy LeaveService leave) {
        return handler("STUDENT_LEAVE", leave);
    }
}
