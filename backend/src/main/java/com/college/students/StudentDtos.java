package com.college.students;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class StudentDtos {

    private StudentDtos() {
    }

    public record StudentSummary(UUID id, UUID userId, String admissionNo, String rollNo, String fullName, String email,
                                 UUID programId, String programCode, UUID batchId, String batchName, UUID sectionId,
                                 String sectionName, int currentTermNo, String status) {
    }

    public record GuardianView(UUID linkId, UUID guardianId, UUID userId, String fullName, String relation, String email,
                               String phone, String occupation, boolean primary, boolean canViewAttendance,
                               boolean canViewResults, boolean canViewFees, boolean hasAccount) {
    }

    public record EnrollmentView(UUID id, String batchName, String sectionName, int termNo, LocalDate fromDate,
                                 LocalDate toDate, String reason, String note) {
    }

    public record StudentDetail(StudentSummary student, String phone, LocalDate dateOfBirth, String gender, String address,
                                String category, String bloodGroup, LocalDate admissionDate, LocalDate graduatedOn,
                                UUID departmentId, List<GuardianView> guardians, List<EnrollmentView> enrollments,
                                String accessLevel, boolean canManage, Long version) {
    }

    public record StudentUpdate(@NotBlank @Size(max = 200) String fullName, @NotBlank @Email String email,
                                @Size(max = 32) String phone, LocalDate dateOfBirth, @Size(max = 20) String gender,
                                @Size(max = 500) String address, @Size(max = 30) String category,
                                @Size(max = 5) String bloodGroup, @NotNull Long version) {
    }

    public record SectionChange(@NotNull UUID sectionId, @NotNull LocalDate effectiveFrom, @Size(max = 500) String note) {
    }

    public record StatusChange(@NotBlank @Pattern(regexp = "ACTIVE|SUSPENDED|WITHDRAWN|TRANSFERRED") String status,
                               @NotNull LocalDate effectiveFrom, @NotBlank @Size(max = 500) String reason) {
    }

    public record GuardianRequest(@NotBlank @Size(max = 200) String fullName, @NotBlank @Size(max = 30) String relation,
                                  @Email @Size(max = 254) String email, @NotBlank @Size(max = 32) String phone,
                                  @Size(max = 100) String occupation, Boolean primary, Boolean canViewAttendance,
                                  Boolean canViewResults, Boolean canViewFees, Boolean createAccount) {
    }

    public record GuardianLinkUpdate(Boolean primary, Boolean canViewAttendance, Boolean canViewResults,
                                     Boolean canViewFees, Boolean active) {
    }

    public record PromotionRequest(@NotNull UUID batchId, int fromTermNo, LocalDate effectiveFrom) {
    }

    public record PromotionPreview(UUID batchId, String batchName, int fromTermNo, int toTermNo, boolean graduation,
                                   int eligible, int skipped, List<String> skippedReasons, Instant previewedAt) {
    }

    public record RosterEntry(UUID studentId, String rollNo, String fullName) {
    }
}
