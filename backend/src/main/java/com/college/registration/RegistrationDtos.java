package com.college.registration;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class RegistrationDtos {

    private RegistrationDtos() {
    }

    public record WindowView(UUID id, UUID termId, String termName, UUID batchId, String batchName, Instant opensAt,
                             Instant closesAt, BigDecimal minCredits, BigDecimal maxCredits, boolean open, Long version) {
    }

    public record WindowInput(@NotNull UUID termId, @NotNull UUID batchId, @NotNull Instant opensAt, @NotNull Instant closesAt,
                              @NotNull @DecimalMin("0") @DecimalMax("60") BigDecimal minCredits,
                              @NotNull @DecimalMin("0") @DecimalMax("60") BigDecimal maxCredits) {
    }

    public record Prerequisite(UUID subjectId, String code, boolean satisfied) {
    }

    /** One subject the student may or must take this term. */
    public record SubjectOption(UUID subjectId, String code, String name, String category, BigDecimal credits,
                                String electiveGroup, UUID offeringId, Integer capacity, long taken,
                                List<Prerequisite> prerequisites, boolean prerequisitesMet, String registrationStatus,
                                UUID registrationId) {
    }

    public record MyRegistration(UUID studentId, String studentName, UUID termId, String termName, int termNo,
                                 UUID curriculumId, String curriculumTitle, WindowView window,
                                 List<SubjectOption> subjects, BigDecimal selectedCredits, String overallStatus,
                                 String decisionNote, List<String> problems) {
    }

    public record SelectInput(@NotNull UUID subjectId) {
    }

    public record DecisionInput(@NotNull UUID termId, @NotBlank @Pattern(regexp = "APPROVE|RETURN") String action,
                                @Size(max = 1000) String note) {
    }

    public record PendingStudent(UUID studentId, String rollNo, String fullName, String section, UUID termId,
                                 String termName, int subjects, BigDecimal credits, Instant submittedAt) {
    }

    public record CategoryProgress(String category, BigDecimal required, BigDecimal earned) {
    }

    public record Backlog(UUID subjectId, String code, String name, String lastResult) {
    }

    public record DegreeProgress(UUID studentId, String studentName, String curriculumTitle, BigDecimal requiredCredits,
                                 BigDecimal earnedCredits, BigDecimal registeredCredits, double percentComplete,
                                 List<CategoryProgress> byCategory, List<Backlog> backlogs, BigDecimal cgpa) {
    }
}
