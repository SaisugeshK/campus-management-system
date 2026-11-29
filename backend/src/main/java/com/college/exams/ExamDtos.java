package com.college.exams;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class ExamDtos {

    private ExamDtos() {
    }

    public record GradeBand(String grade, BigDecimal minPercent, BigDecimal gradePoint, boolean passing) {
    }

    public record GradeRuleView(UUID id, String name, int versionNo, BigDecimal passPercent, int decimals, boolean active,
                                List<GradeBand> bands) {
    }

    public record ExamSummary(UUID id, UUID termId, String termName, String name, String examType, String status,
                              BigDecimal minAttendance, boolean countsForCredits, int papers, int papersModerated,
                              Instant publishedAt, Long version) {
    }

    public record PaperView(UUID id, UUID examId, UUID offeringId, UUID subjectId, String subjectCode, String subjectName,
                            UUID sectionId, String sectionName, String teacherName, LocalDate examDate, LocalTime startTime,
                            int durationMin, UUID roomId, String roomCode, BigDecimal maxMarks, BigDecimal credits,
                            String status, int eligible, int notEligible, int marked, String moderationNote, Long version) {
    }

    public record ExamDetail(ExamSummary summary, String gradeRule, int revaluationDays, List<PaperView> papers,
                             int hallTickets, int ticketsWithheld, List<String> allowedActions) {
    }

    public record ExamInput(@NotNull UUID termId, @NotBlank @Size(max = 200) String name,
                            @NotBlank @Pattern(regexp = "INTERNAL|SEMESTER|SUPPLEMENTARY") String examType,
                            UUID gradeRuleId, @DecimalMin("0") @DecimalMax("100") BigDecimal minAttendance,
                            @Min(0) @Max(60) Integer revaluationDays) {
    }

    public record GenerateInput(List<UUID> sectionIds, @DecimalMin("1") @DecimalMax("1000") BigDecimal maxMarks) {
    }

    public record PaperScheduleInput(@NotNull LocalDate examDate, @NotNull LocalTime startTime,
                                     @NotNull @Min(15) @Max(600) Integer durationMin, UUID roomId,
                                     @NotNull @DecimalMin("1") @DecimalMax("1000") BigDecimal maxMarks) {
    }

    public record EligibilityRow(UUID id, UUID paperId, String subjectCode, UUID studentId, String rollNo, String studentName,
                                 BigDecimal attendancePercent, boolean eligible, String reason, boolean overridden,
                                 String overrideReason) {
    }

    public record OverrideInput(@NotNull Boolean eligible, @NotBlank @Size(max = 1000) String reason) {
    }

    public record HallTicketPaper(String subjectCode, String subjectName, LocalDate examDate, LocalTime startTime,
                                  int durationMin, String roomCode) {
    }

    public record HallTicketView(UUID id, String ticketNo, UUID examId, String examName, String termName, String studentName,
                                 String rollNo, String program, Instant issuedAt, List<HallTicketPaper> papers,
                                 List<String> notEligibleSubjects, boolean feeDuesWarning, String collegeName) {
    }

    public record MarkRow(UUID studentId, String rollNo, String studentName, boolean eligible, BigDecimal marks, boolean absent) {
    }

    public record MarkSheet(PaperView paper, String examName, String examStatus, List<MarkRow> rows, boolean canEnter,
                            boolean canSubmit, boolean canModerate, boolean published) {
    }

    public record MarkInput(@NotNull UUID studentId, @DecimalMin("0") BigDecimal marks, Boolean absent) {
    }

    public record MarksInput(@NotEmpty List<@Valid MarkInput> entries) {
    }

    public record ModerationInput(@NotBlank @Pattern(regexp = "APPROVE|RETURN") String action, @Size(max = 1000) String note,
                                  List<@Valid Adjustment> adjustments) {
    }

    public record Adjustment(@NotNull UUID studentId, @NotNull @DecimalMin("0") BigDecimal marks,
                             @NotBlank @Size(max = 500) String reason) {
    }

    public record ResultRow(UUID id, UUID paperId, UUID subjectId, String subjectCode, String subjectName, BigDecimal marks,
                            BigDecimal maxMarks, BigDecimal percent, String grade, BigDecimal gradePoint, BigDecimal credits,
                            boolean passed, String status, int resultVersion, boolean canRequestRevaluation,
                            String revaluationStatus) {
    }

    public record ExamResult(UUID examId, String examName, String examType, String termName, Instant publishedAt,
                             BigDecimal sgpa, BigDecimal creditsEarned, List<ResultRow> results) {
    }

    public record StudentResults(UUID studentId, String studentName, String rollNo, List<ExamResult> exams) {
    }

    public record PaperStats(UUID paperId, String subjectCode, String sectionName, int appeared, int passed, int absent,
                             int notEligible, BigDecimal average, BigDecimal passPercent) {
    }

    public record RevisionInput(@NotNull UUID studentId, @DecimalMin("0") BigDecimal newMarks, Boolean absent,
                                @NotBlank @Size(max = 1000) String reason) {
    }

    public record RevisionView(UUID id, UUID paperId, String subjectCode, UUID studentId, String studentName, BigDecimal oldMarks,
                               BigDecimal newMarks, boolean newAbsent, String reason, String source, String status,
                               UUID approvalRequestId, Instant createdAt) {
    }

    public record RevaluationInput(@NotBlank @Size(max = 1000) String reason) {
    }

    public record RevaluationView(UUID id, UUID resultId, UUID paperId, String examName, String subjectCode, UUID studentId,
                                  String studentName, String rollNo, BigDecimal currentMarks, BigDecimal maxMarks,
                                  String reason, String status, BigDecimal reviewedMarks, String decisionNote,
                                  Instant createdAt, Instant decidedAt) {
    }

    public record RevaluationDecision(@DecimalMin("0") BigDecimal reviewedMarks, @Size(max = 1000) String note) {
    }
}
