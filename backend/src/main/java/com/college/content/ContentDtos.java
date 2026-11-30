package com.college.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ContentDtos {

    private ContentDtos() {
    }

    // ------------------------------------------------------------------ posts

    public record AudienceRule(@NotBlank @Pattern(regexp = "ALL|STAFF|STUDENTS|ROLE|DEPARTMENT|BATCH") String audience,
                               String roleCode, UUID departmentId, UUID batchId, String label) {
    }

    public record PostInput(@NotBlank @Pattern(regexp = "CIRCULAR|NEWS") String kind,
                            @NotBlank @Size(max = 300) String title,
                            @NotBlank @Size(max = 50000) String body,
                            UUID departmentId,
                            boolean requiresAck,
                            boolean isPublic,
                            Instant publishAt,
                            Instant expiresAt,
                            @NotEmpty @Size(max = 20) List<@Valid AudienceRule> audiences,
                            @Size(max = 500) String changeNote,
                            Long version) {
    }

    public record PostSummary(UUID id, String kind, String referenceNo, String title, String status, String state,
                              UUID departmentId, String departmentName, int currentVersion, Integer publishedVersion,
                              boolean requiresAck, boolean isPublic, Instant publishAt, Instant expiresAt,
                              Instant publishedAt, UUID authorId, String authorName, Boolean acknowledged) {
    }

    public record VersionInfo(int versionNo, String title, String changeNote, String authorName, Instant createdAt,
                              boolean published) {
    }

    /** Draft text of the version under work, shown to its managers alongside the live text. */
    public record DraftText(int versionNo, String title, String body, String changeNote) {
    }

    public record PostDetail(PostSummary summary, String title, String body, Integer shownVersion, DraftText draft,
                             List<AudienceRule> audiences, List<VersionInfo> versions, UUID approvalRequestId,
                             boolean canEdit, boolean canSubmit, boolean canWithdraw, boolean canAcknowledge,
                             boolean canSeeAcknowledgments, long version) {
    }

    public record WithdrawInput(@NotBlank @Size(max = 500) String reason) {
    }

    public record PendingReader(UUID userId, String name, String email) {
    }

    public record AckReport(int versionNo, int audienceSize, int acknowledged, List<PendingReader> pending) {
    }

    public record PublicPost(UUID id, String kind, String referenceNo, String title, String body, Instant publishedAt) {
    }

    // ------------------------------------------------------------------ achievements

    public record AchievementInput(
            @NotBlank @Pattern(regexp = "EXAM_PASSED|CERTIFICATION|QUALIFICATION|FDP|CONFERENCE|PUBLICATION|PATENT|GRANT|AWARD|OTHER") String category,
            @NotBlank @Size(max = 300) String title,
            @Size(max = 300) String issuer,
            @NotNull LocalDate achievedOn,
            @Size(max = 4000) String description,
            @Size(max = 1000) @Pattern(regexp = "^$|https?://.+", message = "must be an http(s) link") String evidenceUrl,
            Long version) {
    }

    public record HistoryItem(String action, String note, String actorName, Instant at) {
    }

    public record AchievementView(UUID id, UUID ownerUserId, String ownerName, String ownerKind, UUID departmentId,
                                  String departmentName, String category, String title, String issuer,
                                  LocalDate achievedOn, String description, String evidenceUrl,
                                  String verificationStatus, String verifiedByName, Instant verifiedAt,
                                  String verificationNote, String publicationStatus, boolean publishPublic,
                                  Instant publishedAt, UUID approvalRequestId, int evidenceFiles, long version,
                                  boolean canEdit, boolean canVerify, boolean canPublish, List<HistoryItem> history) {
    }

    public record VerifyInput(@NotBlank @Pattern(regexp = "VERIFY|RETURN|REJECT") String action,
                              @Size(max = 1000) String note) {
    }

    public record PublishInput(boolean publishPublic) {
    }

    public record PublicAchievement(UUID id, String ownerName, String departmentName, String category, String title,
                                    String issuer, LocalDate achievedOn, String description) {
    }
}
