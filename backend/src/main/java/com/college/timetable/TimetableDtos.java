package com.college.timetable;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class TimetableDtos {

    private TimetableDtos() {
    }

    public record SlotView(UUID id, int seq, String name, LocalTime startTime, LocalTime endTime, String slotType) {
    }

    public record VersionView(UUID id, UUID termId, UUID sectionId, String sectionName, int versionNo, String status,
                              LocalDate effectiveFrom, Instant publishedAt, String note, int entries) {
    }

    public record EntryView(UUID id, int dayOfWeek, UUID slotId, UUID offeringId, String offeringLabel, UUID roomId,
                            String roomCode, UUID staffId, String staffName) {
    }

    public record Conflict(String kind, int dayOfWeek, UUID slotId, String detail) {
    }

    public record VersionDetail(VersionView version, List<EntryView> entries, List<Conflict> conflicts, boolean canManage) {
    }

    public record NewVersionRequest(@NotNull UUID termId, @NotNull UUID sectionId, @NotNull LocalDate effectiveFrom,
                                    Boolean copyFromPublished, @Size(max = 500) String note) {
    }

    public record EntryRequest(@Min(1) @Max(7) int dayOfWeek, @NotNull UUID slotId, @NotNull UUID offeringId, UUID roomId) {
    }

    public record SessionView(UUID id, UUID offeringId, String offeringLabel, UUID sectionId, String sectionName,
                              LocalDate sessionDate, UUID slotId, String slotName, Instant startAt, Instant endAt,
                              UUID roomId, String roomCode, UUID scheduledStaffId, String scheduledStaffName,
                              UUID assignedStaffId, String assignedStaffName, String status, String cancelReason,
                              String attendanceStatus, String origin, boolean substitution) {
    }

    public record CancelRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record RescheduleRequest(@NotNull LocalDate date, @NotNull UUID slotId, UUID roomId, @NotBlank @Size(max = 500) String reason) {
    }

    public record ExtraSessionRequest(@NotNull UUID offeringId, @NotNull LocalDate date, @NotNull UUID slotId, UUID roomId) {
    }

    public record SwapRequest(@NotNull UUID mySessionId, @NotNull UUID otherSessionId, @Size(max = 500) String note) {
    }

    public record SwapView(UUID id, UUID requesterStaffId, String requesterName, UUID counterpartStaffId, String counterpartName,
                           SessionView sessionA, SessionView sessionB, String status, String note, Instant createdAt) {
    }
}
