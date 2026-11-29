package com.college.materials;

import com.college.files.FileAccessPolicy;
import com.college.shared.security.AuthContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/** Who may attach and read files on learning materials, assignments and submissions. */
public final class LearningFilePolicies {

    private LearningFilePolicies() {
    }

    @Component
    public static class MaterialFiles implements FileAccessPolicy {
        private final LearningService learning;

        public MaterialFiles(@Lazy LearningService learning) {
            this.learning = learning;
        }

        @Override
        public String entityType() {
            return "LearningMaterial";
        }

        @Override
        public boolean canAttach(AuthContext ctx, UUID entityId) {
            return learning.material(entityId).map(m -> learning.canManageOffering(ctx, m.getOfferingId())).orElse(false);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID entityId) {
            return learning.material(entityId).map(m -> learning.canManageOffering(ctx, m.getOfferingId())
                    || (m.visibleToStudents(Instant.now()) && learning.isEnrolledStudent(ctx, m.getOfferingId()))).orElse(false);
        }
    }

    @Component
    public static class AssignmentFiles implements FileAccessPolicy {
        private final LearningService learning;

        public AssignmentFiles(@Lazy LearningService learning) {
            this.learning = learning;
        }

        @Override
        public String entityType() {
            return "Assignment";
        }

        @Override
        public boolean canAttach(AuthContext ctx, UUID entityId) {
            return learning.assignmentEntity(entityId).map(a -> learning.canManageOffering(ctx, a.getOfferingId())).orElse(false);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID entityId) {
            return learning.assignmentEntity(entityId).map(a -> learning.canManageOffering(ctx, a.getOfferingId())
                    || (!"DRAFT".equals(a.getStatus()) && learning.isEnrolledStudent(ctx, a.getOfferingId()))).orElse(false);
        }
    }

    @Component
    public static class SubmissionFiles implements FileAccessPolicy {
        private final LearningService learning;

        public SubmissionFiles(@Lazy LearningService learning) {
            this.learning = learning;
        }

        @Override
        public String entityType() {
            return "AssignmentSubmission";
        }

        /** Only the student who owns the submission, while the assignment still accepts work and it is not graded. */
        @Override
        public boolean canAttach(AuthContext ctx, UUID entityId) {
            return learning.submissionEntity(entityId).map(s -> {
                if ("GRADED".equals(s.getStatus())) return false;
                var a = learning.assignmentEntity(s.getAssignmentId()).orElse(null);
                if (a == null || a.acceptsUntil() == null || !Instant.now().isBefore(a.acceptsUntil())) return false;
                return ownStudent(ctx, s.getStudentId());
            }).orElse(false);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID entityId) {
            return learning.submissionEntity(entityId).map(s -> ownStudent(ctx, s.getStudentId())
                    || learning.assignmentEntity(s.getAssignmentId()).map(a -> learning.canManageOffering(ctx, a.getOfferingId())).orElse(false))
                    .orElse(false);
        }

        private boolean ownStudent(AuthContext ctx, UUID studentId) {
            return learning.studentIdOfUser(ctx.userId()).map(studentId::equals).orElse(false);
        }
    }
}
