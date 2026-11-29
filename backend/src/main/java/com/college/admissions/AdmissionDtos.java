package com.college.admissions;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AdmissionDtos {

    private AdmissionDtos() {
    }

    public record ApplicationRequest(@NotBlank @Size(max = 200) String applicantName, @NotBlank @Email @Size(max = 254) String email,
                                     @NotBlank @Size(max = 32) String phone, @NotNull @Past LocalDate dateOfBirth,
                                     @Size(max = 20) String gender, @Size(max = 500) String address, @Size(max = 30) String category,
                                     @NotNull UUID programId, UUID academicYearId, @Size(max = 200) String previousInstitution,
                                     @DecimalMin("0") @DecimalMax("100") BigDecimal previousScore,
                                     @NotBlank @Size(max = 200) String guardianName, @NotBlank @Size(max = 30) String guardianRelation,
                                     @NotBlank @Size(max = 32) String guardianPhone, @Email @Size(max = 254) String guardianEmail,
                                     Long version) {
    }

    public record ApplicationSummary(UUID id, String applicationNo, String applicantName, String email, String phone,
                                     UUID programId, String programCode, String status, String source,
                                     boolean documentsVerified, Instant submittedAt, Instant createdAt, Long version) {
    }

    public record EventView(String fromStatus, String toStatus, String actorName, String note, Instant createdAt) {
    }

    public record ApplicationDetail(ApplicationSummary application, ApplicationRequest form, String reviewNotes,
                                    String decisionNotes, Instant decidedAt, Instant offerExpiresAt, UUID targetBatchId,
                                    UUID targetSectionId, UUID studentId, List<EventView> history, List<String> allowedActions) {
    }

    public record NoteRequest(@Size(max = 2000) String note) {
    }

    public record DocumentReview(boolean verified, @Size(max = 2000) String notes) {
    }

    public record DecisionRequest(@NotBlank @Pattern(regexp = "ACCEPT|REJECT|WAITLIST") String decision,
                                  @Size(max = 2000) String notes, @Min(1) @Max(90) Integer offerValidDays,
                                  UUID targetBatchId, UUID targetSectionId) {
    }

    public record EnrollResult(UUID studentId, String admissionNo, String rollNo, UUID sectionId, String sectionName) {
    }

    public record PublicStatusRequest(@NotBlank @Size(max = 32) String applicationNo, @NotBlank @Email String email) {
    }

    public record PublicStatus(String applicationNo, String applicantName, String programName, String status,
                               String message, Instant offerExpiresAt) {
    }

    public record OfferView(String applicationNo, String applicantName, String programName, Instant offerExpiresAt, String status) {
    }

    public record TokenRequest(@NotBlank @Size(max = 200) String token) {
    }
}
