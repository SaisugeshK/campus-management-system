package com.college.materials;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class LearningDtos {

    private LearningDtos() {
    }

    public record CourseCard(UUID offeringId, String subjectCode, String subjectName, String sectionName, String teacherName,
                             int materials, int openAssignments, String myRole) {
    }

    public record MaterialView(UUID id, UUID offeringId, String title, String description, String kind, String url,
                               Integer unitNo, boolean published, Instant visibleFrom, Instant createdAt, Long version) {
    }

    public record MaterialInput(@NotNull UUID offeringId, @NotBlank @Size(max = 300) String title,
                                @Size(max = 4000) String description,
                                @NotBlank @Pattern(regexp = "NOTE|SLIDES|LINK|VIDEO|READING") String kind,
                                @Size(max = 1000) @Pattern(regexp = "^$|https?://.+", message = "must be an http(s) link") String url,
                                @Min(1) @Max(20) Integer unitNo, Boolean published, Instant visibleFrom) {
    }

    public record AssignmentView(UUID id, UUID offeringId, String title, String instructions, Instant dueAt, Instant lateUntil,
                                 BigDecimal maxMarks, String status, int submissions, int graded, String mySubmissionStatus,
                                 BigDecimal myMarks, Long version) {
    }

    public record AssignmentInput(@NotNull UUID offeringId, @NotBlank @Size(max = 300) String title,
                                  @Size(max = 8000) String instructions, @NotNull Instant dueAt, Instant lateUntil,
                                  @NotNull @DecimalMin("1") @DecimalMax("1000") BigDecimal maxMarks) {
    }

    public record SubmissionView(UUID id, UUID assignmentId, UUID studentId, String rollNo, String studentName,
                                 String textAnswer, Instant submittedAt, boolean late, String status, BigDecimal marks,
                                 String feedback, Instant gradedAt, Long version) {
    }

    public record SubmissionInput(@Size(max = 8000) String textAnswer) {
    }

    public record GradeInput(@NotNull @DecimalMin("0") BigDecimal marks, @Size(max = 4000) String feedback,
                             @NotBlank @Pattern(regexp = "GRADED|RETURNED") String status) {
    }

    /** Roster row for the teacher: who has and has not submitted. */
    public record RosterSubmission(UUID studentId, String rollNo, String studentName, SubmissionView submission) {
    }

    public record AssignmentDetail(AssignmentView assignment, boolean canManage, boolean canSubmit, Instant acceptsUntil,
                                   SubmissionView mySubmission, List<RosterSubmission> roster) {
    }

    public record CourseDetail(UUID offeringId, String label, String teacherName, boolean canManage,
                               List<MaterialView> materials, List<AssignmentView> assignments, double lessonPlanPercent) {
    }
}
