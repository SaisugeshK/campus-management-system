package com.college.attendance;

import com.college.timetable.TimetableDtos.SessionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class AttendanceDtos {

    private AttendanceDtos() {
    }

    public record SheetRow(UUID studentId, String rollNo, String fullName, String status, String originalStatus,
                           String remarks, UUID recordId, boolean onApprovedLeave, boolean correctionPending) {
    }

    public record Sheet(SessionView session, List<SheetRow> rows, boolean canMark, boolean canRequestCorrection,
                        Instant markingOpensAt, Instant lockAt, String message) {
    }

    public record Mark(@NotNull UUID studentId, @NotBlank @Pattern(regexp = "PRESENT|ABSENT|LATE|EXCUSED") String status,
                       @Size(max = 300) String remarks) {
    }

    public record SubmitRequest(@NotEmpty List<@Valid Mark> marks) {
    }

    public record CorrectionRequest(@NotNull UUID recordId, @NotBlank @Pattern(regexp = "PRESENT|ABSENT|LATE|EXCUSED") String toStatus,
                                    @NotBlank @Size(max = 1000) String reason) {
    }

    public record CorrectionView(UUID id, UUID recordId, String studentName, String sessionLabel, LocalDate sessionDate,
                                 String fromStatus, String toStatus, String reason, String status, UUID approvalRequestId,
                                 Instant createdAt, Instant appliedAt) {
    }

    public record SubjectStats(UUID offeringId, String subject, int conducted, int present, int late, int absent, int excused,
                               double percent, boolean shortage) {
    }

    public record StudentSummary(UUID studentId, String fullName, String rollNo, double overallPercent, double minimumPercent,
                                 boolean excusedInDenominator, List<SubjectStats> subjects) {
    }

    public record OfferingRow(UUID studentId, String rollNo, String fullName, int conducted, int present, int absent,
                              int excused, double percent, boolean shortage) {
    }

    public record OfferingReport(UUID offeringId, String label, int sessionsConducted, int sessionsCancelled,
                                 double minimumPercent, List<OfferingRow> rows) {
    }

    public record StaffDayRow(UUID staffId, String employeeNo, String fullName, String departmentName, String status,
                              LocalTime checkIn, LocalTime checkOut, String source, String remarks) {
    }

    public record StaffMark(@NotNull UUID staffId, @NotBlank @Pattern(regexp = "PRESENT|ABSENT|LATE|HALF_DAY|ON_LEAVE|ON_DUTY") String status,
                            LocalTime checkIn, LocalTime checkOut, @Size(max = 300) String remarks) {
    }

    public record StaffMarkRequest(@NotNull LocalDate day, @NotEmpty List<@Valid StaffMark> marks) {
    }

    public record BiometricRow(@NotBlank String employeeNo, @NotNull LocalDate day, LocalTime checkIn, LocalTime checkOut) {
    }

    public record BiometricImport(@NotEmpty @Size(max = 5000) List<@Valid BiometricRow> rows) {
    }

    public record ImportResult(int imported, int skipped, List<String> problems) {
    }
}
