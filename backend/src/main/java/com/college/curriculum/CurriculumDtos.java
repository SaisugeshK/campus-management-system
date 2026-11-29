package com.college.curriculum;

import jakarta.validation.Valid;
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
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class CurriculumDtos {

    private CurriculumDtos() {
    }

    public record VersionSummary(UUID id, UUID programId, String programCode, int versionNo, String title, String status,
                                 Integer effectiveFromYear, BigDecimal totalCredits, int subjects, int batches,
                                 Instant approvedAt, Long version) {
    }

    public record OutcomeView(String code, String description) {
    }

    public record CurriculumSubjectView(UUID id, UUID subjectId, String subjectCode, String subjectName, int termNo,
                                        String category, BigDecimal credits, String electiveGroup,
                                        List<UUID> prerequisiteIds, List<String> prerequisiteCodes,
                                        List<OutcomeView> outcomes) {
    }

    public record BatchMapping(UUID batchId, String batchName, LocalDate fromDate, LocalDate toDate, String reason) {
    }

    public record VersionDetail(VersionSummary summary, BigDecimal minCredits, String notes, UUID basedOnId,
                                UUID approvalRequestId, List<CurriculumSubjectView> subjects, List<BatchMapping> batches,
                                List<String> allowedActions) {
    }

    public record NewVersionInput(@NotNull UUID programId, @NotBlank @Size(max = 200) String title,
                                  @Min(2000) @Max(2100) Integer effectiveFromYear,
                                  @DecimalMin("0") @DecimalMax("400") BigDecimal minCredits,
                                  @Size(max = 4000) String notes, UUID basedOnId) {
    }

    public record VersionUpdate(@NotBlank @Size(max = 200) String title, @Min(2000) @Max(2100) Integer effectiveFromYear,
                                @DecimalMin("0") @DecimalMax("400") BigDecimal minCredits, @Size(max = 4000) String notes,
                                @NotNull Long version) {
    }

    public record OutcomeInput(@NotBlank @Size(max = 20) String code, @NotBlank @Size(max = 1000) String description) {
    }

    public record SubjectInput(@NotNull UUID subjectId, @NotNull @Min(1) @Max(12) Integer termNo,
                               @NotBlank @Pattern(regexp = "CORE|ELECTIVE|LAB|PROJECT") String category,
                               @NotNull @DecimalMin("0") @DecimalMax("40") BigDecimal credits,
                               @Size(max = 50) String electiveGroup, List<UUID> prerequisiteIds,
                               List<@Valid OutcomeInput> outcomes) {
    }

    public record MapBatchInput(@NotNull UUID batchId, @Size(max = 500) String reason) {
    }

    public record LessonPlanView(UUID id, UUID offeringId, int unitNo, String topic, LocalDate plannedDate, BigDecimal hours,
                                 String outcomeCodes, String status, LocalDate completedOn, String notes, Long version) {
    }

    public record LessonPlanInput(@NotNull UUID offeringId, @Min(1) @Max(20) Integer unitNo,
                                  @NotBlank @Size(max = 500) String topic, LocalDate plannedDate,
                                  @DecimalMin("0.5") @DecimalMax("20") BigDecimal hours,
                                  @Size(max = 200) String outcomeCodes, @Size(max = 2000) String notes) {
    }

    public record LessonPlanProgress(UUID offeringId, String offeringLabel, int planned, int done, double percentDone,
                                     List<LessonPlanView> items, boolean canEdit) {
    }

    public record CompleteInput(@NotBlank @Pattern(regexp = "DONE|SKIPPED|PLANNED") String status, LocalDate completedOn,
                                @Size(max = 2000) String notes) {
    }
}
