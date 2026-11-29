package com.college.appointments;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class AppointmentDtos {

    private AppointmentDtos() {
    }

    // ---------------------------------------------------------------- calendars and availability

    /** A calendar the current user can manage: their own, or one delegated to them. */
    public record CalendarView(UUID hostId, String hostName, boolean own, String timezone) {
    }

    public record HostView(UUID hostId, String hostName, String timezone, List<String> roles) {
    }

    public record AvailabilityView(UUID id, UUID hostId, int dayOfWeek, LocalTime startTime, LocalTime endTime,
                                   int slotMinutes, int bufferMinutes, int maxPerDay, String location, String mode,
                                   String timezone, LocalDate validFrom, LocalDate validTo, boolean active, Long version) {
    }

    public record AvailabilityInput(@NotNull UUID hostId, @NotNull @Min(1) @Max(7) Integer dayOfWeek,
                                    @NotNull LocalTime startTime, @NotNull LocalTime endTime,
                                    @NotNull @Min(5) @Max(240) Integer slotMinutes, @Min(0) @Max(120) Integer bufferMinutes,
                                    @Min(1) @Max(50) Integer maxPerDay, @Size(max = 200) String location,
                                    @Pattern(regexp = "IN_PERSON|ONLINE") String mode, @Size(max = 64) String timezone,
                                    @NotNull LocalDate validFrom, LocalDate validTo, Boolean active) {
    }

    public record BlockView(UUID id, UUID hostId, Instant startAt, Instant endAt, String reason) {
    }

    public record BlockInput(@NotNull UUID hostId, @NotNull Instant startAt, @NotNull Instant endAt,
                             @Size(max = 200) String reason) {
    }

    /** One bookable (or already taken) slot. Busy slots never reveal who booked them or why. */
    public record SlotView(Instant startAt, Instant endAt, boolean available, String reason, String location, String mode) {
    }

    // ---------------------------------------------------------------- bookings

    public record RecurrenceInput(@NotBlank @Pattern(regexp = "WEEKLY|BIWEEKLY|MONTHLY") String frequency,
                                  @NotNull @Min(2) @Max(52) Integer occurrences) {
    }

    public record BookingInput(@NotNull UUID hostId, @NotNull Instant startAt, Instant endAt,
                               @NotBlank @Size(max = 300) String title, @Size(max = 4000) String purpose,
                               @Size(max = 200) String location, @Pattern(regexp = "IN_PERSON|ONLINE") String mode,
                               @Size(max = 20) List<UUID> participantIds, @Valid RecurrenceInput recurrence) {
    }

    public record DecisionInput(@NotBlank @Pattern(regexp = "ACCEPT|REJECT") String action, @Size(max = 1000) String note,
                                @Pattern(regexp = "SINGLE|SERIES") String scope) {
    }

    public record ProposalInput(@NotNull Instant startAt, @NotNull Instant endAt, @Size(max = 1000) String note) {
    }

    public record ProposalResponseInput(@NotNull Boolean accept, @Size(max = 1000) String note) {
    }

    public record CancelInput(@NotBlank @Size(max = 1000) String reason, @Pattern(regexp = "SINGLE|FOLLOWING") String scope) {
    }

    public record OutcomeInput(@NotBlank @Pattern(regexp = "COMPLETED|NO_SHOW") String status) {
    }

    public record ParticipantResponseInput(@NotBlank @Pattern(regexp = "ACCEPTED|DECLINED") String response) {
    }

    public record ParticipantView(UUID userId, String name, String response) {
    }

    public record AppointmentSummary(UUID id, UUID hostId, String hostName, UUID requesterId, String requesterName,
                                     String title, Instant startAt, Instant endAt, String location, String mode,
                                     String status, Instant reservationExpiresAt, Instant proposedStartAt,
                                     Instant proposedEndAt, UUID seriesId, Integer occurrenceNo, String myRole) {
    }

    public record NoteView(UUID id, UUID authorId, String authorName, String content, String visibility, Instant createdAt) {
    }

    public record ActionItemView(UUID id, UUID appointmentId, String appointmentTitle, String title, UUID assigneeId,
                                 String assigneeName, LocalDate dueDate, String status, Long version) {
    }

    public record SeriesView(UUID id, String frequency, int occurrences, String status) {
    }

    public record AppointmentDetail(AppointmentSummary summary, String purpose, String decisionNote, String decidedByName,
                                    String decidedOnBehalfOfName, String proposedByName, String cancelReason,
                                    List<ParticipantView> participants, List<NoteView> notes,
                                    List<ActionItemView> actions, SeriesView series, List<String> allowedActions,
                                    String hostTimezone) {
    }

    public record NoteInput(@NotBlank @Size(max = 8000) String content,
                            @Pattern(regexp = "PARTICIPANTS|HOST_ONLY") String visibility) {
    }

    public record ActionItemInput(@NotBlank @Size(max = 500) String title, UUID assigneeId, LocalDate dueDate) {
    }

    public record ActionItemUpdate(@NotBlank @Pattern(regexp = "OPEN|DONE|DROPPED") String status) {
    }
}
