package com.college.academics;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public final class AcademicsDtos {

    private AcademicsDtos() {
    }

    public record SubjectView(UUID id, UUID departmentId, String departmentName, String code, String name, BigDecimal credits,
                              String subjectType, int weeklyHours, boolean active, Long version) {
    }

    public record SubjectRequest(@NotNull UUID departmentId, @NotBlank @Size(max = 32) String code, @NotBlank @Size(max = 200) String name,
                                 @NotNull @DecimalMin("0") @DecimalMax("40") BigDecimal credits,
                                 @NotBlank @Pattern(regexp = "THEORY|LAB|PROJECT|ELECTIVE") String subjectType,
                                 @Min(0) @Max(20) int weeklyHours, Boolean active) {
    }

    public record OfferingView(UUID id, UUID termId, String termName, UUID subjectId, String subjectCode, String subjectName,
                               int weeklyHours, UUID sectionId, String sectionName, UUID staffId, String staffName,
                               boolean elective, String status, Long version) {
    }

    public record OfferingRequest(@NotNull UUID termId, @NotNull UUID subjectId, @NotNull UUID sectionId, @NotNull UUID staffId,
                                  Boolean elective, Boolean allowOverload, @Size(max = 300) String overloadReason) {
    }
}
