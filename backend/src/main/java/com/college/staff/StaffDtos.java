package com.college.staff;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class StaffDtos {

    private StaffDtos() {
    }

    public record StaffSummary(UUID id, UUID userId, String employeeNo, String fullName, String email, String phone,
                               String staffType, String designation, UUID departmentId, String departmentName,
                               String status, LocalDate joiningDate) {
    }

    public record Qualification(UUID id, String degree, String institution, Integer yearCompleted, String specialization) {
    }

    public record AssignmentHistory(UUID id, UUID departmentId, String departmentName, String designation,
                                    LocalDate fromDate, LocalDate toDate, String note) {
    }

    public record ClearanceView(UUID id, String kind, String item, String ownerRole, String status, String note,
                                String doneByName, Instant doneAt, boolean canComplete) {
    }

    public record Workload(int maxWeeklyHours, int timetableHours, int substitutionsThisWeek, int sessionsThisWeek,
                           List<String> offerings) {
    }

    public record StaffDetail(StaffSummary staff, LocalDate dateOfBirth, String gender, String specialization,
                              int maxWeeklyHours, LocalDate exitDate, List<Qualification> qualifications,
                              List<AssignmentHistory> assignments, List<ClearanceView> onboarding,
                              List<ClearanceView> exit, Workload workload, boolean canManage, Long version) {
    }

    public record StaffRequest(@NotBlank @Size(max = 200) String fullName, @NotBlank @Email @Size(max = 254) String email,
                               @Size(max = 32) String phone, @NotBlank @Pattern(regexp = "TEACHING|NON_TEACHING") String staffType,
                               @NotBlank @Size(max = 100) String designation, @NotNull UUID departmentId,
                               @NotNull LocalDate joiningDate, LocalDate dateOfBirth, @Size(max = 20) String gender,
                               @Size(max = 200) String specialization, @Min(0) @Max(60) Integer maxWeeklyHours,
                               Boolean sendInvitation, Long version) {
    }

    public record TransferRequest(@NotNull UUID departmentId, @NotBlank @Size(max = 100) String designation,
                                  @NotNull LocalDate effectiveFrom, @Size(max = 500) String note) {
    }

    public record QualificationRequest(@NotBlank @Size(max = 100) String degree, @NotBlank @Size(max = 200) String institution,
                                       @Min(1950) @Max(2100) Integer yearCompleted, @Size(max = 200) String specialization) {
    }

    public record ExitRequest(@NotNull LocalDate lastWorkingDay, @Size(max = 500) String reason) {
    }

    public record ClearanceUpdate(@NotBlank @Pattern(regexp = "DONE|WAIVED|PENDING") String status, @Size(max = 500) String note) {
    }

    public record OpeningView(UUID id, String title, UUID departmentId, String departmentName, String staffType,
                              int positions, String description, String status, LocalDate closesOn, long candidates,
                              long hired, Long version) {
    }

    public record OpeningRequest(@NotBlank @Size(max = 200) String title, @NotNull UUID departmentId,
                                 @NotBlank @Pattern(regexp = "TEACHING|NON_TEACHING") String staffType,
                                 @Min(1) @Max(100) int positions, @Size(max = 4000) String description,
                                 @Pattern(regexp = "OPEN|ON_HOLD|CLOSED") String status, LocalDate closesOn) {
    }

    public record CandidateView(UUID id, UUID openingId, String fullName, String email, String phone, String stage,
                                String notes, Instant interviewAt, UUID staffId, Long version) {
    }

    public record CandidateRequest(@NotBlank @Size(max = 200) String fullName, @NotBlank @Email String email,
                                   @Size(max = 32) String phone, @Size(max = 4000) String notes) {
    }

    public record CandidateStageRequest(@NotBlank @Pattern(regexp = "APPLIED|SHORTLISTED|INTERVIEW|OFFERED|HIRED|REJECTED|WITHDRAWN") String stage,
                                        @Size(max = 4000) String notes, Instant interviewAt, @Size(max = 100) String designation,
                                        LocalDate joiningDate) {
    }
}
