package com.college.events;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * Approval hooks for the permission types people raise from the generic request form. They do not own creation, so
 * the generic form keeps working; they check details on submission and schedule the approved event exactly once.
 */
public final class EventSupport {

    private EventSupport() {
    }

    abstract static class PermissionHook implements ApprovalEffectHandler {
        private final EventService events;

        PermissionHook(EventService events) {
            this.events = events;
        }

        @Override
        public boolean ownsCreation() {
            return false;
        }

        @Override
        public void onSubmitted(ApprovalRequest request) {
            events.validate(request);
        }

        @Override
        public void onApproved(ApprovalRequest request) {
            events.onApproved(request);
        }

        @Override
        public void onRevoked(ApprovalRequest request) {
            events.onRevoked(request);
        }
    }

    @Component
    public static class EventHook extends PermissionHook {
        public EventHook(@Lazy EventService events) {
            super(events);
        }

        @Override
        public String requestType() {
            return "EVENT";
        }
    }

    @Component
    public static class GuestLectureHook extends PermissionHook {
        public GuestLectureHook(@Lazy EventService events) {
            super(events);
        }

        @Override
        public String requestType() {
            return "GUEST_LECTURE";
        }
    }

    @Component
    public static class IndustrialVisitHook extends PermissionHook {
        public IndustrialVisitHook(@Lazy EventService events) {
            super(events);
        }

        @Override
        public String requestType() {
            return "INDUSTRIAL_VISIT";
        }
    }

    @Component
    public static class ConferenceHook extends PermissionHook {
        public ConferenceHook(@Lazy EventService events) {
            super(events);
        }

        @Override
        public String requestType() {
            return "CONFERENCE";
        }
    }

    @Component
    public static class ExternalExamHook extends PermissionHook {
        public ExternalExamHook(@Lazy EventService events) {
            super(events);
        }

        @Override
        public String requestType() {
            return "EXTERNAL_EXAM";
        }
    }
}
