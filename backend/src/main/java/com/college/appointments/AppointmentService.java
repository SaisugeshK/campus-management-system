package com.college.appointments;

import com.college.appointments.AppointmentDtos.*;
import com.college.approvals.DelegationService;
import com.college.approvals.domain.Delegation;
import com.college.notifications.NotificationService;
import com.college.organization.CalendarDayRepository;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Authority calendars and appointments (PLAN.md 6.3).
 *
 * <ul>
 *   <li>Hosts (users with {@code appointments.host}) publish weekly availability; holidays, calendar blocks, buffers and a
 *       daily cap remove slots.</li>
 *   <li>A request reserves its slot until {@code appointments.reservation_minutes} elapse; the database exclusion
 *       constraint makes overlapping live bookings impossible even under concurrent requests.</li>
 *   <li>The host, or an assistant holding an active APPOINTMENTS delegation, accepts, rejects or proposes a new time.
 *       Reschedules always need the other side's confirmation.</li>
 *   <li>Recurring series are finite ({@code appointments.max_recurrence}); occurrences can be changed individually.</li>
 *   <li>Purpose, notes and attachments are visible only to the host side, the requester and invited participants;
 *       host-only notes are visible to the host and the note's author.</li>
 * </ul>
 * Accepting an appointment never approves any related event, budget or permission request.
 */
@Service
@Transactional
public class AppointmentService {

    static final String SUBJECT = "Appointment";
    private static final int MAX_RANGE_DAYS = 62;

    private final AppointmentRepository appointments;
    private final AvailabilityRuleRepository rules;
    private final CalendarBlockRepository blocks;
    private final AppointmentParticipantRepository participants;
    private final MeetingNoteRepository notes;
    private final ActionItemRepository actions;
    private final RecurrenceSeriesRepository series;
    private final CalendarDayRepository calendar;
    private final DelegationService delegations;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final PolicyService policy;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public AppointmentService(AppointmentRepository appointments, AvailabilityRuleRepository rules,
                              CalendarBlockRepository blocks, AppointmentParticipantRepository participants,
                              MeetingNoteRepository notes, ActionItemRepository actions, RecurrenceSeriesRepository series,
                              CalendarDayRepository calendar, DelegationService delegations, CurrentUser currentUser,
                              AuditService audit, NotificationService notifications, PolicyService policy,
                              Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.appointments = appointments;
        this.rules = rules;
        this.blocks = blocks;
        this.participants = participants;
        this.notes = notes;
        this.actions = actions;
        this.series = series;
        this.calendar = calendar;
        this.delegations = delegations;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.policy = policy;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== calendars, hosts, availability

    /** Calendars the user can manage: their own (if they may host) and any delegated to them. */
    @Transactional(readOnly = true)
    public List<CalendarView> calendars() {
        AuthContext ctx = currentUser.get();
        List<CalendarView> out = new ArrayList<>();
        if (ctx.has("appointments.host")) out.add(new CalendarView(ctx.userId(), ctx.displayName(), true, timezoneOf(ctx.userId())));
        List<UUID> delegators = delegations.delegatorsFor(ctx.userId(), Delegation.SCOPE_APPOINTMENTS);
        Map<UUID, String> names = lookups.users(delegators);
        for (UUID d : delegators) {
            if (!d.equals(ctx.userId())) out.add(new CalendarView(d, names.get(d), false, timezoneOf(d)));
        }
        return out;
    }

    /** Hosts that currently publish availability. */
    @Transactional(readOnly = true)
    public List<HostView> hosts(String q) {
        currentUser.require("appointments.book");
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase() + "%";
        Map<UUID, HostView> out = new LinkedHashMap<>();
        jdbc.query("""
                select u.id, u.display_name, min(r.timezone) tz,
                       (select string_agg(distinct ro.name, ', ') from user_roles ur join roles ro on ro.id = ur.role_id
                         where ur.user_id = u.id and ur.revoked_at is null) roles
                from availability_rules r join users u on u.id = r.host_user_id
                where r.active and u.status = 'ACTIVE' and (r.valid_to is null or r.valid_to >= current_date)
                  and (cast(? as text) is null or lower(u.display_name) like cast(? as text))
                group by u.id, u.display_name order by u.display_name
                """, rs -> {
            UUID id = (UUID) rs.getObject(1);
            String roles = rs.getString(4);
            out.put(id, new HostView(id, rs.getString(2), rs.getString(3),
                    roles == null ? List.of() : List.of(roles.split(", "))));
        }, like, like);
        return List.copyOf(out.values());
    }

    @Transactional(readOnly = true)
    public List<AvailabilityView> availability(UUID hostId) {
        requireManage(hostId);
        return rules.findByHostUserIdOrderByDayOfWeekAscStartTimeAsc(hostId).stream().map(AppointmentService::view).toList();
    }

    public AvailabilityView saveAvailability(UUID id, AvailabilityInput in) {
        AuthContext ctx = requireManage(in.hostId());
        if (!currentUser.load(in.hostId()).has("appointments.host")) {
            throw ApiException.rule("not_a_host", "This user is not permitted to publish availability");
        }
        if (!in.endTime().isAfter(in.startTime())) throw ApiException.badRequest("invalid_times", "End time must be after start time");
        if (in.validTo() != null && in.validTo().isBefore(in.validFrom())) {
            throw ApiException.badRequest("invalid_dates", "Valid-to must not be before valid-from");
        }
        int slot = in.slotMinutes();
        if (Duration.between(in.startTime(), in.endTime()).toMinutes() < slot) {
            throw ApiException.badRequest("window_too_short", "The window is shorter than one slot");
        }
        String tz = in.timezone() == null || in.timezone().isBlank() ? props.zone().getId() : in.timezone().trim();
        try {
            ZoneId.of(tz);
        } catch (DateTimeException e) {
            throw ApiException.badRequest("invalid_timezone", "Unknown timezone " + tz);
        }
        AvailabilityRule r;
        if (id == null) {
            r = new AvailabilityRule();
            r.setHostUserId(in.hostId());
        } else {
            r = rules.findById(id).orElseThrow(() -> ApiException.notFound("Availability rule"));
            if (!r.getHostUserId().equals(in.hostId())) throw ApiException.badRequest("host_mismatch", "A rule cannot move to another calendar");
        }
        r.setDayOfWeek(in.dayOfWeek());
        r.setStartTime(in.startTime());
        r.setEndTime(in.endTime());
        r.setSlotMinutes(slot);
        r.setBufferMinutes(in.bufferMinutes() == null ? 0 : in.bufferMinutes());
        r.setMaxPerDay(in.maxPerDay() == null ? 8 : in.maxPerDay());
        r.setLocation(blankToNull(in.location()));
        r.setMode(in.mode() == null ? "IN_PERSON" : in.mode());
        r.setTimezone(tz);
        r.setValidFrom(in.validFrom());
        r.setValidTo(in.validTo());
        if (in.active() != null) r.setActive(in.active());
        r = rules.save(r);
        audit.record(id == null ? "availability.create" : "availability.update", "AvailabilityRule", r.getId(),
                "Day " + r.getDayOfWeek() + " " + r.getStartTime() + "-" + r.getEndTime(), null, behalf(ctx, in.hostId()));
        return view(r);
    }

    public void deactivateAvailability(UUID id) {
        AvailabilityRule r = rules.findById(id).orElseThrow(() -> ApiException.notFound("Availability rule"));
        AuthContext ctx = requireManage(r.getHostUserId());
        r.setActive(false);
        rules.save(r);
        audit.record("availability.deactivate", "AvailabilityRule", id, "Deactivated", null, behalf(ctx, r.getHostUserId()));
    }

    @Transactional(readOnly = true)
    public List<BlockView> blocks(UUID hostId, Instant from, Instant to) {
        requireManage(hostId);
        Instant f = from == null ? Instant.now().minus(1, ChronoUnit.DAYS) : from;
        Instant t = to == null ? f.plus(90, ChronoUnit.DAYS) : to;
        return blocks.findOverlapping(hostId, f, t).stream().map(AppointmentService::view).toList();
    }

    public BlockView addBlock(BlockInput in) {
        AuthContext ctx = requireManage(in.hostId());
        if (!in.endAt().isAfter(in.startAt())) throw ApiException.badRequest("invalid_times", "End must be after start");
        if (Duration.between(in.startAt(), in.endAt()).toDays() > 60) {
            throw ApiException.badRequest("too_long", "A single block can cover at most 60 days");
        }
        CalendarBlock b = new CalendarBlock();
        b.setHostUserId(in.hostId());
        b.setStartAt(in.startAt());
        b.setEndAt(in.endAt());
        b.setReason(blankToNull(in.reason()));
        b.setCreatedBy(ctx.userId());
        b = blocks.save(b);
        audit.record("calendar_block.create", "CalendarBlock", b.getId(), "Blocked " + b.getStartAt() + " – " + b.getEndAt(),
                null, behalf(ctx, in.hostId()));
        // Existing bookings are not cancelled automatically; the host is told which ones now clash.
        long clashes = appointments.findLiveOverlapping(in.hostId(), in.startAt(), in.endAt()).size();
        if (clashes > 0) {
            notifications.notify(in.hostId(), "appointment", "Blocked time overlaps " + clashes + " booking(s)",
                    "Review and reschedule or cancel them if needed.", "/appointments/calendar");
        }
        return view(b);
    }

    public void removeBlock(UUID id) {
        CalendarBlock b = blocks.findById(id).orElseThrow(() -> ApiException.notFound("Calendar block"));
        AuthContext ctx = requireManage(b.getHostUserId());
        blocks.delete(b);
        audit.record("calendar_block.delete", "CalendarBlock", id, "Removed block", null, behalf(ctx, b.getHostUserId()));
    }

    // ================================================================== slots

    /** Slots for a host between two dates (host timezone). Busy slots show only that they are taken. */
    @Transactional(readOnly = true)
    public List<SlotView> slots(UUID hostId, LocalDate from, LocalDate to) {
        currentUser.require("appointments.book");
        LocalDate f = from == null ? LocalDate.now(zoneOfHost(hostId)) : from;
        LocalDate t = to == null ? f.plusDays(13) : to;
        if (t.isBefore(f)) throw ApiException.badRequest("invalid_dates", "End date must not be before start date");
        if (ChronoUnit.DAYS.between(f, t) > MAX_RANGE_DAYS) throw ApiException.badRequest("range_too_large", "At most 62 days at a time");
        return computeSlots(hostId, f, t, null);
    }

    private List<SlotView> computeSlots(UUID hostId, LocalDate from, LocalDate to, UUID ignoreAppointment) {
        List<AvailabilityRule> active = rules.findByHostUserIdAndActiveTrue(hostId);
        if (active.isEmpty()) return List.of();
        Instant now = Instant.now();
        Instant rangeStart = from.atStartOfDay(ZoneId.of(active.get(0).getTimezone())).minus(1, ChronoUnit.DAYS).toInstant();
        Instant rangeEnd = to.plusDays(2).atStartOfDay(ZoneId.of(active.get(0).getTimezone())).toInstant();
        List<Appointment> booked = appointments.findLiveOverlapping(hostId, rangeStart, rangeEnd).stream()
                .filter(a -> !a.getId().equals(ignoreAppointment) && !isStale(a, now)).toList();
        List<CalendarBlock> blocked = blocks.findOverlapping(hostId, rangeStart, rangeEnd);
        List<SlotView> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (calendar.isHoliday(d, null)) continue;
            final LocalDate day = d;
            for (AvailabilityRule r : active) {
                if (r.getDayOfWeek() != day.getDayOfWeek().getValue()) continue;
                if (day.isBefore(r.getValidFrom()) || (r.getValidTo() != null && day.isAfter(r.getValidTo()))) continue;
                ZoneId zone = ZoneId.of(r.getTimezone());
                Instant dayStart = day.atStartOfDay(zone).toInstant();
                Instant dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant();
                long dayCount = booked.stream().filter(a -> a.getStartAt().compareTo(dayStart) >= 0 && a.getStartAt().isBefore(dayEnd)).count();
                boolean full = dayCount >= r.getMaxPerDay();
                Duration slot = Duration.ofMinutes(r.getSlotMinutes());
                Duration buffer = Duration.ofMinutes(r.getBufferMinutes());
                for (LocalTime tm = r.getStartTime(); !tm.plus(slot).isAfter(r.getEndTime()) && !tm.plus(slot).equals(LocalTime.MIDNIGHT);
                     tm = tm.plus(slot).plus(buffer)) {
                    Instant s = ZonedDateTime.of(day, tm, zone).toInstant();
                    Instant e = s.plus(slot);
                    String reason = null;
                    if (!s.isAfter(now)) reason = "Past";
                    else if (blocked.stream().anyMatch(b -> overlaps(b.getStartAt(), b.getEndAt(), s, e))) reason = "Unavailable";
                    else if (booked.stream().anyMatch(a -> overlaps(a.getStartAt().minus(buffer), a.getEndAt().plus(buffer), s, e))) reason = "Booked";
                    else if (full) reason = "Day full";
                    out.add(new SlotView(s, e, reason == null, reason, r.getLocation(), r.getMode()));
                    if (tm.plus(slot).plus(buffer).isBefore(tm)) break; // wrapped past midnight
                }
            }
        }
        out.sort(Comparator.comparing(SlotView::startAt));
        return out;
    }

    // ================================================================== booking

    public AppointmentDetail book(BookingInput in) {
        AuthContext ctx = currentUser.require("appointments.book");
        UUID host = in.hostId();
        requireActiveUser(host);
        boolean hostSide = canManage(ctx, host);
        if (host.equals(ctx.userId()) && (in.participantIds() == null || in.participantIds().isEmpty())) {
            throw ApiException.badRequest("no_participants", "Invite at least one participant to a meeting on your own calendar");
        }
        lockHost(host);
        expireStale();

        List<Instant[]> times = occurrences(in, host, hostSide);
        RecurrenceSeries s = null;
        if (in.recurrence() != null) {
            s = new RecurrenceSeries();
            s.setHostUserId(host);
            s.setOrganizerId(ctx.userId());
            s.setFrequency(in.recurrence().frequency());
            s.setOccurrences(times.size());
            s.setTitle(in.title().trim());
            s = series.save(s);
        }
        Set<UUID> invited = participantSet(in.participantIds(), host, hostSide ? null : ctx.userId());
        Instant now = Instant.now();
        Instant expiry = now.plus(policy.getInt("appointments.reservation_minutes", 60), ChronoUnit.MINUTES);
        Appointment first = null;
        int n = 0;
        for (Instant[] t : times) {
            n++;
            if (!hostSide) requireSlotFree(host, t[0], t[1], null, true);
            else requireNotBlocked(host, t[0], t[1]);
            Appointment a = new Appointment();
            a.setHostUserId(host);
            a.setRequesterId(ctx.userId());
            a.setTitle(in.title().trim());
            a.setPurpose(blankToNull(in.purpose()));
            a.setStartAt(t[0]);
            a.setEndAt(t[1]);
            a.setLocation(blankToNull(in.location()) != null ? in.location().trim() : ruleFor(host, t[0]).map(AvailabilityRule::getLocation).orElse(null));
            a.setMode(in.mode() != null ? in.mode() : ruleFor(host, t[0]).map(AvailabilityRule::getMode).orElse("IN_PERSON"));
            if (hostSide) {
                // The host (or their assistant) is scheduling on their own calendar: no review step.
                a.setStatus("ACCEPTED");
                a.setDecidedBy(ctx.userId());
                a.setDecidedOnBehalfOf(ctx.userId().equals(host) ? null : host);
            } else {
                a.setStatus("PENDING");
                a.setReservationExpiresAt(expiry);
            }
            if (s != null) {
                a.setSeriesId(s.getId());
                a.setOccurrenceNo(n);
            }
            a = insert(a);
            for (UUID p : invited) {
                AppointmentParticipant ap = new AppointmentParticipant();
                ap.setAppointmentId(a.getId());
                ap.setUserId(p);
                participants.save(ap);
            }
            if (first == null) first = a;
        }
        String when = describe(first.getStartAt(), host) + (times.size() > 1 ? " (+" + (times.size() - 1) + " more)" : "");
        audit.record("appointment.request", SUBJECT, first.getId(), first.getTitle() + " at " + when,
                Map.of("host", host, "occurrences", times.size(), "status", first.getStatus()));
        if (hostSide) {
            notifications.notifyAll(invited, "appointment", "Meeting scheduled: " + first.getTitle(), when, link(first));
            if (!ctx.userId().equals(host)) {
                notifications.notify(host, "appointment", "Your assistant scheduled: " + first.getTitle(), when, link(first));
            }
        } else {
            Set<UUID> hostSideUsers = hostSideRecipients(host);
            notifications.notifyAll(hostSideUsers, "appointment", "Appointment request: " + first.getTitle(),
                    ctx.displayName() + " requests " + when, link(first));
        }
        return detail(first.getId());
    }

    private List<Instant[]> occurrences(BookingInput in, UUID host, boolean hostSide) {
        Instant start = in.startAt();
        Instant end = in.endAt();
        if (end == null) {
            int minutes = ruleFor(host, start).map(AvailabilityRule::getSlotMinutes)
                    .orElseThrow(() -> ApiException.rule("outside_availability", "That time is outside the host's published availability"));
            end = start.plus(minutes, ChronoUnit.MINUTES);
        }
        if (!end.isAfter(start)) throw ApiException.badRequest("invalid_times", "End must be after start");
        if (Duration.between(start, end).toHours() > 8) throw ApiException.badRequest("too_long", "A meeting can last at most 8 hours");
        if (!start.isAfter(Instant.now())) throw ApiException.badRequest("in_past", "Choose a time in the future");
        List<Instant[]> out = new ArrayList<>();
        if (in.recurrence() == null) {
            out.add(new Instant[]{start, end});
            return out;
        }
        int max = policy.getInt("appointments.max_recurrence", 26);
        int count = in.recurrence().occurrences();
        if (count > max) throw ApiException.rule("too_many_occurrences", "A series can have at most " + max + " occurrences");
        ZoneId zone = zoneOfHost(host);
        ZonedDateTime zs = start.atZone(zone);
        Duration len = Duration.between(start, end);
        for (int i = 0; i < count; i++) {
            ZonedDateTime occ = switch (in.recurrence().frequency()) {
                case "WEEKLY" -> zs.plusWeeks(i);
                case "BIWEEKLY" -> zs.plusWeeks(2L * i);
                default -> zs.plusMonths(i);
            };
            out.add(new Instant[]{occ.toInstant(), occ.toInstant().plus(len)});
        }
        return out;
    }

    // ================================================================== host decisions

    public AppointmentDetail decide(UUID id, DecisionInput in) {
        Appointment a = lockAppointment(id);
        AuthContext ctx = requireManage(a.getHostUserId());
        boolean accept = "ACCEPT".equals(in.action());
        if (!accept && (in.note() == null || in.note().isBlank())) {
            throw ApiException.badRequest("note_required", "Give the requester a reason when rejecting");
        }
        List<Appointment> targets = new ArrayList<>();
        if ("SERIES".equals(in.scope()) && a.getSeriesId() != null) {
            for (Appointment o : appointments.findBySeriesIdOrderByOccurrenceNo(a.getSeriesId())) {
                Appointment locked = o.getId().equals(a.getId()) ? a : lockAppointment(o.getId());
                if ("PENDING".equals(locked.getStatus())) targets.add(locked);
            }
        } else {
            targets.add(a);
        }
        Instant now = Instant.now();
        int changed = 0;
        for (Appointment t : targets) {
            if (!"PENDING".equals(t.getStatus())) {
                throw ApiException.conflict("not_pending", "This request has already been " + t.getStatus().toLowerCase().replace('_', ' '));
            }
            if (isStale(t, now)) {
                if (targets.size() == 1) throw ApiException.conflict("reservation_expired", "The reservation expired before it was reviewed");
                continue;
            }
            t.setStatus(accept ? "ACCEPTED" : "REJECTED");
            t.setReservationExpiresAt(null);
            t.setDecisionNote(blankToNull(in.note()));
            t.setDecidedBy(ctx.userId());
            t.setDecidedOnBehalfOf(ctx.userId().equals(t.getHostUserId()) ? null : t.getHostUserId());
            appointments.save(t);
            changed++;
        }
        if (changed == 0) throw ApiException.conflict("nothing_to_decide", "No pending occurrences remain");
        audit.record(accept ? "appointment.accept" : "appointment.reject", SUBJECT, a.getId(),
                a.getTitle() + (changed > 1 ? " (" + changed + " occurrences)" : ""), null, behalf(ctx, a.getHostUserId()));
        String title = (accept ? "Appointment confirmed: " : "Appointment declined: ") + a.getTitle();
        String body = describe(a.getStartAt(), a.getHostUserId()) + (in.note() == null || in.note().isBlank() ? "" : " — " + in.note().trim());
        notifications.notify(a.getRequesterId(), "appointment", title, body, link(a));
        if (accept) notifications.notifyAll(participantIds(a.getId()), "appointment", "Meeting invitation: " + a.getTitle(), body, link(a));
        return detail(a.getId());
    }

    /** Either side proposes a new time. The host side may counter a pending request; anyone may move an accepted one. */
    public AppointmentDetail propose(UUID id, ProposalInput in) {
        Appointment a = lockAppointment(id);
        AuthContext ctx = currentUser.get();
        boolean hostSide = canManage(ctx, a.getHostUserId());
        boolean requester = a.getRequesterId().equals(ctx.userId());
        if (!hostSide && !requester) throw ApiException.forbidden("Only the host side or the requester can propose a new time");
        if (!"ACCEPTED".equals(a.getStatus()) && !("PENDING".equals(a.getStatus()) && hostSide)) {
            throw ApiException.conflict("cannot_reschedule", "A new time can only be proposed for an accepted meeting, or by the host for a pending request");
        }
        if ("PENDING".equals(a.getStatus()) && isStale(a, Instant.now())) {
            throw ApiException.conflict("reservation_expired", "The reservation expired before it was reviewed");
        }
        if (!in.endAt().isAfter(in.startAt())) throw ApiException.badRequest("invalid_times", "End must be after start");
        if (!in.startAt().isAfter(Instant.now())) throw ApiException.badRequest("in_past", "Choose a time in the future");
        lockHost(a.getHostUserId());
        requireSlotFree(a.getHostUserId(), in.startAt(), in.endAt(), a.getId(), !hostSide);
        a.setPreviousStatus(a.getStatus());
        a.setStatus("RESCHEDULE_PROPOSED");
        a.setReservationExpiresAt(null);
        a.setProposedStartAt(in.startAt());
        a.setProposedEndAt(in.endAt());
        a.setProposedBy(ctx.userId());
        a.setDecisionNote(blankToNull(in.note()));
        appointments.save(a);
        audit.record("appointment.propose", SUBJECT, a.getId(), "Proposed " + describe(in.startAt(), a.getHostUserId()),
                null, hostSide ? behalf(ctx, a.getHostUserId()) : null);
        Set<UUID> recipients = hostSide ? Set.of(a.getRequesterId()) : hostSideRecipients(a.getHostUserId());
        notifications.notifyAll(recipients, "appointment", "New time proposed: " + a.getTitle(),
                describe(in.startAt(), a.getHostUserId()) + " — please confirm or decline", link(a));
        return detail(a.getId());
    }

    /** The side that did not propose confirms or declines the new time. */
    public AppointmentDetail respondToProposal(UUID id, ProposalResponseInput in) {
        Appointment a = lockAppointment(id);
        AuthContext ctx = currentUser.get();
        if (!"RESCHEDULE_PROPOSED".equals(a.getStatus())) throw ApiException.conflict("no_proposal", "There is no pending proposal");
        boolean proposerHostSide = canManage(a.getProposedBy(), a.getHostUserId());
        boolean meHostSide = canManage(ctx, a.getHostUserId());
        boolean meRequester = a.getRequesterId().equals(ctx.userId());
        boolean allowed = proposerHostSide ? meRequester && !ctx.userId().equals(a.getProposedBy()) : meHostSide;
        if (!allowed) throw ApiException.forbidden("The other side must confirm the proposed time");
        String note = blankToNull(in.note());
        if (in.accept()) {
            Instant oldStart = a.getStartAt();
            a.setStartAt(a.getProposedStartAt());
            a.setEndAt(a.getProposedEndAt());
            a.setStatus("ACCEPTED");
            a.setDecidedBy(ctx.userId());
            a.setDecidedOnBehalfOf(meHostSide && !ctx.userId().equals(a.getHostUserId()) ? a.getHostUserId() : null);
            clearProposal(a);
            a.setDecisionNote(note);
            insert(a);
            // Invited participants confirm again for the new time.
            for (AppointmentParticipant p : participants.findByAppointmentId(a.getId())) {
                p.setResponse("PENDING");
                participants.save(p);
            }
            audit.record("appointment.reschedule", SUBJECT, a.getId(),
                    "Moved from " + describe(oldStart, a.getHostUserId()) + " to " + describe(a.getStartAt(), a.getHostUserId()));
            Set<UUID> all = new LinkedHashSet<>(participantIds(a.getId()));
            all.add(a.getRequesterId());
            all.addAll(hostSideRecipients(a.getHostUserId()));
            all.remove(ctx.userId());
            notifications.notifyAll(all, "appointment", "Meeting rescheduled: " + a.getTitle(),
                    "Now " + describe(a.getStartAt(), a.getHostUserId()), link(a));
        } else {
            String back = a.getPreviousStatus();
            clearProposal(a);
            if ("ACCEPTED".equals(back)) {
                a.setStatus("ACCEPTED");
                a.setDecisionNote(note);
            } else {
                // A declined counter-offer ends the original request; the requester can book another slot.
                a.setStatus("CANCELLED");
                a.setCancelReason(note == null ? "Proposed time declined" : note);
                a.setCancelledBy(ctx.userId());
            }
            appointments.save(a);
            audit.record("appointment.proposal_declined", SUBJECT, a.getId(), "Proposal declined; now " + a.getStatus());
            Set<UUID> recipients = proposerHostSide ? hostSideRecipients(a.getHostUserId()) : Set.of(a.getRequesterId());
            notifications.notifyAll(recipients, "appointment", "Proposed time declined: " + a.getTitle(),
                    "ACCEPTED".equals(a.getStatus()) ? "The meeting stays at its original time" : "The request was withdrawn", link(a));
        }
        return detail(a.getId());
    }

    public AppointmentDetail cancel(UUID id, CancelInput in) {
        Appointment a = lockAppointment(id);
        AuthContext ctx = currentUser.get();
        boolean hostSide = canManage(ctx, a.getHostUserId());
        if (!hostSide && !a.getRequesterId().equals(ctx.userId())) throw ApiException.forbidden("Only the host side or the requester can cancel");
        List<Appointment> targets = new ArrayList<>();
        if ("FOLLOWING".equals(in.scope()) && a.getSeriesId() != null) {
            for (Appointment o : appointments.findBySeriesIdOrderByOccurrenceNo(a.getSeriesId())) {
                if (o.getOccurrenceNo() >= a.getOccurrenceNo()) targets.add(o.getId().equals(a.getId()) ? a : lockAppointment(o.getId()));
            }
        } else {
            targets.add(a);
        }
        int n = 0;
        for (Appointment t : targets) {
            if (!t.isLive()) continue;
            t.setStatus("CANCELLED");
            t.setCancelReason(in.reason().trim());
            t.setCancelledBy(ctx.userId());
            t.setReservationExpiresAt(null);
            clearProposal(t);
            appointments.save(t);
            n++;
        }
        if (n == 0) throw ApiException.conflict("not_live", "This appointment is already " + a.getStatus().toLowerCase().replace('_', ' '));
        if (a.getSeriesId() != null && appointments.findBySeriesIdOrderByOccurrenceNo(a.getSeriesId()).stream().noneMatch(Appointment::isLive)) {
            series.findById(a.getSeriesId()).ifPresent(sr -> {
                sr.setStatus("CANCELLED");
                series.save(sr);
            });
        }
        audit.record("appointment.cancel", SUBJECT, a.getId(), a.getTitle() + (n > 1 ? " (" + n + " occurrences)" : "") + ": " + in.reason().trim(),
                null, hostSide ? behalf(ctx, a.getHostUserId()) : null);
        Set<UUID> all = new LinkedHashSet<>(participantIds(a.getId()));
        all.add(a.getRequesterId());
        all.addAll(hostSideRecipients(a.getHostUserId()));
        all.remove(ctx.userId());
        notifications.notifyAll(all, "appointment", "Meeting cancelled: " + a.getTitle(),
                describe(a.getStartAt(), a.getHostUserId()) + (n > 1 ? " and " + (n - 1) + " later occurrence(s)" : "") + " — " + in.reason().trim(), link(a));
        return detail(a.getId());
    }

    public AppointmentDetail recordOutcome(UUID id, OutcomeInput in) {
        Appointment a = lockAppointment(id);
        AuthContext ctx = requireManage(a.getHostUserId());
        if (!"ACCEPTED".equals(a.getStatus())) throw ApiException.conflict("not_accepted", "Only an accepted meeting can be completed");
        if (a.getStartAt().isAfter(Instant.now())) throw ApiException.rule("not_started", "The meeting has not started yet");
        a.setStatus(in.status());
        appointments.save(a);
        audit.record("appointment.outcome", SUBJECT, a.getId(), in.status(), null, behalf(ctx, a.getHostUserId()));
        return detail(a.getId());
    }

    public AppointmentDetail respondAsParticipant(UUID id, ParticipantResponseInput in) {
        Appointment a = appointments.findById(id).orElseThrow(() -> ApiException.notFound("Appointment"));
        UUID me = currentUser.id();
        AppointmentParticipant p = participants.findByAppointmentIdAndUserId(id, me)
                .orElseThrow(() -> ApiException.forbidden("You are not invited to this meeting"));
        if (!a.isLive()) throw ApiException.conflict("not_live", "This meeting is no longer active");
        p.setResponse(in.response());
        participants.save(p);
        notifications.notify(a.getRequesterId().equals(me) ? a.getHostUserId() : a.getRequesterId(), "appointment",
                currentUser.get().displayName() + " " + in.response().toLowerCase() + ": " + a.getTitle(), null, link(a));
        return detail(id);
    }

    // ================================================================== notes and action items

    public NoteView addNote(UUID id, NoteInput in) {
        Appointment a = appointments.findById(id).orElseThrow(() -> ApiException.notFound("Appointment"));
        AuthContext ctx = currentUser.get();
        requireVisible(ctx, a);
        String visibility = in.visibility() == null ? "PARTICIPANTS" : in.visibility();
        if ("HOST_ONLY".equals(visibility) && !canManage(ctx, a.getHostUserId())) {
            throw ApiException.forbidden("Only the host side can write host-only notes");
        }
        if (List.of("PENDING", "REJECTED", "EXPIRED").contains(a.getStatus())) {
            throw ApiException.rule("not_held", "Notes can be added once the meeting is confirmed");
        }
        MeetingNote n = new MeetingNote();
        n.setAppointmentId(id);
        n.setAuthorId(ctx.userId());
        n.setContent(in.content().trim());
        n.setVisibility(visibility);
        n = notes.save(n);
        audit.record("meeting_note.create", SUBJECT, id, "Note added (" + visibility + ")");
        return new NoteView(n.getId(), n.getAuthorId(), ctx.displayName(), n.getContent(), n.getVisibility(), n.getCreatedAt());
    }

    public ActionItemView addAction(UUID id, ActionItemInput in) {
        Appointment a = appointments.findById(id).orElseThrow(() -> ApiException.notFound("Appointment"));
        AuthContext ctx = currentUser.get();
        // Outsiders get 404 rather than 403, so meeting ids are not confirmed (same as the other endpoints).
        requireVisible(ctx, a);
        if (!canManage(ctx, a.getHostUserId()) && !a.getRequesterId().equals(ctx.userId())) {
            throw ApiException.forbidden("Only the host side or the requester can add action items");
        }
        if (in.assigneeId() != null) {
            Set<UUID> allowed = new HashSet<>(participantIds(id));
            allowed.add(a.getHostUserId());
            allowed.add(a.getRequesterId());
            if (!allowed.contains(in.assigneeId())) throw ApiException.badRequest("assignee_not_participant", "Assign actions to someone in the meeting");
        }
        ActionItem item = new ActionItem();
        item.setAppointmentId(id);
        item.setTitle(in.title().trim());
        item.setAssigneeId(in.assigneeId());
        item.setDueDate(in.dueDate());
        item.setCreatedBy(ctx.userId());
        item = actions.save(item);
        audit.record("action_item.create", SUBJECT, id, item.getTitle());
        if (in.assigneeId() != null && !in.assigneeId().equals(ctx.userId())) {
            notifications.notify(in.assigneeId(), "appointment", "Action item: " + item.getTitle(),
                    "From " + a.getTitle() + (in.dueDate() == null ? "" : ", due " + in.dueDate()), link(a));
        }
        return actionViews(List.of(item)).get(0);
    }

    public ActionItemView updateAction(UUID actionId, ActionItemUpdate in) {
        ActionItem item = actions.findById(actionId).orElseThrow(() -> ApiException.notFound("Action item"));
        Appointment a = appointments.findById(item.getAppointmentId()).orElseThrow();
        AuthContext ctx = currentUser.get();
        boolean allowed = ctx.userId().equals(item.getAssigneeId()) || ctx.userId().equals(item.getCreatedBy())
                || canManage(ctx, a.getHostUserId());
        if (!allowed) throw ApiException.forbidden("Only the assignee, its creator or the host side can update this item");
        item.setStatus(in.status());
        item = actions.save(item);
        audit.record("action_item.update", SUBJECT, a.getId(), item.getTitle() + " → " + in.status());
        return actionViews(List.of(item)).get(0);
    }

    @Transactional(readOnly = true)
    public List<ActionItemView> myActions() {
        return actionViews(actions.findByAssigneeIdAndStatusOrderByDueDateAsc(currentUser.id(), "OPEN"));
    }

    // ================================================================== reads

    /** Appointments the user can see in a period: as requester, participant, host or delegated assistant. */
    @Transactional(readOnly = true)
    public List<AppointmentSummary> list(Instant from, Instant to, UUID hostId) {
        AuthContext ctx = currentUser.get();
        Instant f = from == null ? Instant.now().minus(30, ChronoUnit.DAYS) : from;
        Instant t = to == null ? f.plus(120, ChronoUnit.DAYS) : to;
        if (Duration.between(f, t).toDays() > 400) throw ApiException.badRequest("range_too_large", "At most 400 days at a time");
        Set<UUID> managed = managedCalendars(ctx);
        List<Appointment> found;
        if (hostId != null) {
            if (!managed.contains(hostId)) throw ApiException.forbidden("You do not manage this calendar");
            found = appointments.findVisible(Set.of(hostId), UUID.randomUUID(), f, t);
        } else {
            found = appointments.findVisible(managed.isEmpty() ? Set.of(UUID.randomUUID()) : managed, ctx.userId(), f, t);
        }
        return summaries(ctx, found, managed);
    }

    @Transactional(readOnly = true)
    public AppointmentDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        Appointment a = appointments.findById(id).orElseThrow(() -> ApiException.notFound("Appointment"));
        requireVisible(ctx, a);
        Set<UUID> managed = managedCalendars(ctx);
        boolean hostSide = managed.contains(a.getHostUserId());
        AppointmentSummary s = summaries(ctx, List.of(a), managed).get(0);
        List<AppointmentParticipant> ps = participants.findByAppointmentId(id);
        List<MeetingNote> ns = notes.findByAppointmentIdOrderByCreatedAtAsc(id).stream()
                .filter(n -> !"HOST_ONLY".equals(n.getVisibility()) || ctx.userId().equals(a.getHostUserId()) || ctx.userId().equals(n.getAuthorId()))
                .toList();
        Set<UUID> ids = new HashSet<>();
        ps.forEach(p -> ids.add(p.getUserId()));
        ns.forEach(n -> ids.add(n.getAuthorId()));
        ids.add(a.getDecidedBy());
        ids.add(a.getDecidedOnBehalfOf());
        ids.add(a.getProposedBy());
        Map<UUID, String> names = lookups.users(ids);
        SeriesView sv = a.getSeriesId() == null ? null : series.findById(a.getSeriesId())
                .map(r -> new SeriesView(r.getId(), r.getFrequency(), r.getOccurrences(), r.getStatus())).orElse(null);
        return new AppointmentDetail(s, a.getPurpose(), a.getDecisionNote(), names.get(a.getDecidedBy()),
                names.get(a.getDecidedOnBehalfOf()), names.get(a.getProposedBy()), a.getCancelReason(),
                ps.stream().map(p -> new ParticipantView(p.getUserId(), names.get(p.getUserId()), p.getResponse())).toList(),
                ns.stream().map(n -> new NoteView(n.getId(), n.getAuthorId(), names.get(n.getAuthorId()), n.getContent(), n.getVisibility(), n.getCreatedAt())).toList(),
                actionViews(actions.findByAppointmentIdOrderByCreatedAtAsc(id)),
                sv, allowedActions(ctx, a, hostSide), timezoneOf(a.getHostUserId()));
    }

    /** True when the user may see the appointment's details and files. */
    @Transactional(readOnly = true)
    public boolean canSee(AuthContext ctx, UUID appointmentId) {
        return appointments.findById(appointmentId).map(a -> isVisible(ctx, a)).orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean canAttach(AuthContext ctx, UUID appointmentId) {
        return appointments.findById(appointmentId)
                .map(a -> a.isLive() && (a.getRequesterId().equals(ctx.userId()) || canManage(ctx, a.getHostUserId())))
                .orElse(false);
    }

    // ================================================================== expiry

    /** Expires pending requests whose reservation lapsed, freeing their slots, and tells the requester. */
    public int expireStale() {
        List<Appointment> stale = appointments.findStale(Instant.now());
        for (Appointment a : stale) expire(a);
        return stale.size();
    }

    private void expire(Appointment a) {
        a.setStatus("EXPIRED");
        appointments.save(a);
        audit.recordAs(null, "appointment.expire", SUBJECT, a.getId(), "Reservation expired without a decision");
        notifications.notify(a.getRequesterId(), "appointment", "Appointment request expired: " + a.getTitle(),
                "The host did not respond in time. Please choose another slot.", link(a), "appt-expired-" + a.getId());
    }

    // ================================================================== helpers

    private List<String> allowedActions(AuthContext ctx, Appointment a, boolean hostSide) {
        List<String> out = new ArrayList<>();
        boolean requester = a.getRequesterId().equals(ctx.userId());
        boolean started = !a.getStartAt().isAfter(Instant.now());
        switch (a.getStatus()) {
            case "PENDING" -> {
                if (hostSide) out.addAll(List.of("ACCEPT", "REJECT", "PROPOSE"));
                if (hostSide || requester) out.add("CANCEL");
            }
            case "ACCEPTED" -> {
                if (!started && (hostSide || requester)) out.add("PROPOSE");
                if (hostSide || requester) out.add("CANCEL");
                if (hostSide && started) out.addAll(List.of("COMPLETE", "NO_SHOW"));
            }
            case "RESCHEDULE_PROPOSED" -> {
                boolean proposerHost = a.getProposedBy() != null && canManage(a.getProposedBy(), a.getHostUserId());
                if ((proposerHost && requester && !ctx.userId().equals(a.getProposedBy())) || (!proposerHost && hostSide)) {
                    out.add("RESPOND_PROPOSAL");
                }
                if (hostSide || requester) out.add("CANCEL");
            }
            default -> {
            }
        }
        if (a.isLive() && participants.findByAppointmentIdAndUserId(a.getId(), ctx.userId()).isPresent()) out.add("RSVP");
        if (!List.of("PENDING", "REJECTED", "EXPIRED").contains(a.getStatus())) {
            out.add("ADD_NOTE");
            if (hostSide || requester) out.add("ADD_ACTION");
        }
        return out;
    }

    private List<AppointmentSummary> summaries(AuthContext ctx, List<Appointment> list, Set<UUID> managed) {
        Set<UUID> ids = new HashSet<>();
        list.forEach(a -> {
            ids.add(a.getHostUserId());
            ids.add(a.getRequesterId());
        });
        Map<UUID, String> names = lookups.users(ids);
        Instant now = Instant.now();
        return list.stream().map(a -> {
            String role = a.getHostUserId().equals(ctx.userId()) ? "HOST" : managed.contains(a.getHostUserId()) ? "ASSISTANT"
                    : a.getRequesterId().equals(ctx.userId()) ? "REQUESTER" : "PARTICIPANT";
            String status = "PENDING".equals(a.getStatus()) && isStale(a, now) ? "EXPIRED" : a.getStatus();
            return new AppointmentSummary(a.getId(), a.getHostUserId(), names.get(a.getHostUserId()), a.getRequesterId(),
                    names.get(a.getRequesterId()), a.getTitle(), a.getStartAt(), a.getEndAt(), a.getLocation(), a.getMode(),
                    status, a.getReservationExpiresAt(), a.getProposedStartAt(), a.getProposedEndAt(), a.getSeriesId(),
                    a.getOccurrenceNo(), role);
        }).toList();
    }

    private List<ActionItemView> actionViews(List<ActionItem> list) {
        Set<UUID> users = new HashSet<>();
        Set<UUID> appts = new HashSet<>();
        list.forEach(i -> {
            users.add(i.getAssigneeId());
            appts.add(i.getAppointmentId());
        });
        Map<UUID, String> names = lookups.users(users);
        Map<UUID, String> titles = new java.util.HashMap<>();
        appointments.findAllById(appts).forEach(a -> titles.put(a.getId(), a.getTitle()));
        return list.stream().map(i -> new ActionItemView(i.getId(), i.getAppointmentId(), titles.get(i.getAppointmentId()),
                i.getTitle(), i.getAssigneeId(), names.get(i.getAssigneeId()), i.getDueDate(), i.getStatus(), i.getVersion())).toList();
    }

    /** Free of blocks and other live bookings (with buffers); optionally also inside published availability. */
    private void requireSlotFree(UUID host, Instant start, Instant end, UUID ignore, boolean mustFitAvailability) {
        requireNotBlocked(host, start, end);
        Instant now = Instant.now();
        if (mustFitAvailability) {
            ZoneId zone = zoneOfHost(host);
            LocalDate day = start.atZone(zone).toLocalDate();
            List<SlotView> slots = computeSlots(host, day, day, ignore);
            SlotView match = slots.stream().filter(s -> s.startAt().equals(start) && s.endAt().equals(end)).findFirst()
                    .orElseThrow(() -> ApiException.rule("outside_availability", "That time is not one of the host's published slots"));
            if (!match.available()) throw ApiException.conflict("slot_unavailable", "That slot is no longer available (" + match.reason().toLowerCase() + ")");
        } else {
            int buffer = ruleFor(host, start).map(AvailabilityRule::getBufferMinutes).orElse(0);
            boolean clash = appointments.findLiveOverlapping(host, start.minus(buffer, ChronoUnit.MINUTES), end.plus(buffer, ChronoUnit.MINUTES))
                    .stream().anyMatch(a -> !a.getId().equals(ignore) && !isStale(a, now));
            if (clash) throw ApiException.conflict("slot_unavailable", "The host already has a booking at " + describe(start, host));
        }
    }

    private void requireNotBlocked(UUID host, Instant start, Instant end) {
        if (!blocks.findOverlapping(host, start, end).isEmpty()) {
            throw ApiException.conflict("slot_unavailable", "The host is unavailable at " + describe(start, host));
        }
    }

    /** Insert relying on the exclusion constraint as the final guard against overlapping concurrent bookings. */
    private Appointment insert(Appointment a) {
        try {
            return appointments.saveAndFlush(a);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("slot_unavailable", "That time was just taken (" + describe(a.getStartAt(), a.getHostUserId()) + ")");
        }
    }

    private static void clearProposal(Appointment a) {
        a.setProposedStartAt(null);
        a.setProposedEndAt(null);
        a.setProposedBy(null);
        a.setPreviousStatus(null);
    }

    private Set<UUID> participantSet(List<UUID> ids, UUID host, UUID requester) {
        Set<UUID> out = new LinkedHashSet<>();
        if (ids == null) return out;
        for (UUID id : ids) {
            if (id == null || id.equals(host) || id.equals(requester)) continue;
            out.add(id);
        }
        if (!out.isEmpty()) {
            Integer active = jdbc.queryForObject("select count(*) from users where status = 'ACTIVE' and id = any(?)",
                    Integer.class, (Object) out.toArray(new UUID[0]));
            if (active == null || active != out.size()) throw ApiException.badRequest("invalid_participant", "Every participant must have an active account");
        }
        return out;
    }

    private List<UUID> participantIds(UUID appointmentId) {
        return participants.findByAppointmentId(appointmentId).stream().map(AppointmentParticipant::getUserId).toList();
    }

    /** Host plus assistants currently delegated to manage the host's calendar. */
    private Set<UUID> hostSideRecipients(UUID host) {
        Set<UUID> out = new LinkedHashSet<>();
        out.add(host);
        out.addAll(jdbc.queryForList("""
                select delegate_id from delegations where delegator_id = ? and scope = 'APPOINTMENTS'
                  and revoked_at is null and valid_from <= now() and valid_to > now()
                """, UUID.class, host));
        return out;
    }

    private Set<UUID> managedCalendars(AuthContext ctx) {
        Set<UUID> out = new HashSet<>(delegations.delegatorsFor(ctx.userId(), Delegation.SCOPE_APPOINTMENTS));
        out.add(ctx.userId());
        return out;
    }

    private boolean canManage(AuthContext ctx, UUID host) {
        return canManage(ctx.userId(), host);
    }

    private boolean canManage(UUID user, UUID host) {
        return user != null && (user.equals(host) || delegations.isDelegate(user, host, Delegation.SCOPE_APPOINTMENTS));
    }

    private AuthContext requireManage(UUID host) {
        AuthContext ctx = currentUser.get();
        if (!canManage(ctx, host)) throw ApiException.forbidden("You do not manage this calendar");
        return ctx;
    }

    private boolean isVisible(AuthContext ctx, Appointment a) {
        return a.getRequesterId().equals(ctx.userId()) || canManage(ctx, a.getHostUserId())
                || participants.findByAppointmentIdAndUserId(a.getId(), ctx.userId()).isPresent();
    }

    private void requireVisible(AuthContext ctx, Appointment a) {
        // Not found rather than forbidden, so ids of other people's meetings are not confirmed.
        if (!isVisible(ctx, a)) throw ApiException.notFound("Appointment");
    }

    private Appointment lockAppointment(UUID id) {
        Appointment a = appointments.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Appointment"));
        requireVisible(currentUser.get(), a);
        return a;
    }

    /** Serialises bookings per host so the daily cap and buffer checks cannot race. */
    private void lockHost(UUID host) {
        jdbc.query("select pg_advisory_xact_lock(?)", rs -> {
        }, host.getMostSignificantBits() ^ host.getLeastSignificantBits());
    }

    private void requireActiveUser(UUID id) {
        Integer n = jdbc.queryForObject("select count(*) from users where id = ? and status = 'ACTIVE'", Integer.class, id);
        if (n == null || n == 0) throw ApiException.notFound("Host");
    }

    private java.util.Optional<AvailabilityRule> ruleFor(UUID host, Instant at) {
        return rules.findByHostUserIdAndActiveTrue(host).stream().filter(r -> {
            ZonedDateTime z = at.atZone(ZoneId.of(r.getTimezone()));
            LocalTime t = z.toLocalTime();
            LocalDate d = z.toLocalDate();
            return r.getDayOfWeek() == z.getDayOfWeek().getValue() && !t.isBefore(r.getStartTime()) && t.isBefore(r.getEndTime())
                    && !d.isBefore(r.getValidFrom()) && (r.getValidTo() == null || !d.isAfter(r.getValidTo()));
        }).findFirst();
    }

    private String timezoneOf(UUID host) {
        return rules.findByHostUserIdAndActiveTrue(host).stream().map(AvailabilityRule::getTimezone).filter(Objects::nonNull)
                .findFirst().orElse(props.zone().getId());
    }

    private ZoneId zoneOfHost(UUID host) {
        return ZoneId.of(timezoneOf(host));
    }

    private String describe(Instant at, UUID host) {
        ZonedDateTime z = at.atZone(zoneOfHost(host));
        return z.toLocalDate() + " " + z.toLocalTime().truncatedTo(ChronoUnit.MINUTES) + " " + z.getZone().getId();
    }

    private static boolean isStale(Appointment a, Instant now) {
        return "PENDING".equals(a.getStatus()) && a.getReservationExpiresAt() != null && a.getReservationExpiresAt().isBefore(now);
    }

    private static boolean overlaps(Instant s1, Instant e1, Instant s2, Instant e2) {
        return s1.isBefore(e2) && s2.isBefore(e1);
    }

    /** The calendar owner when an assistant acts for them, for the audit trail. */
    private static UUID behalf(AuthContext ctx, UUID host) {
        return ctx.userId().equals(host) ? null : host;
    }

    private static String link(Appointment a) {
        return "/appointments/" + a.getId();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static AvailabilityView view(AvailabilityRule r) {
        return new AvailabilityView(r.getId(), r.getHostUserId(), r.getDayOfWeek(), r.getStartTime(), r.getEndTime(),
                r.getSlotMinutes(), r.getBufferMinutes(), r.getMaxPerDay(), r.getLocation(), r.getMode(), r.getTimezone(),
                r.getValidFrom(), r.getValidTo(), r.isActive(), r.getVersion());
    }

    private static BlockView view(CalendarBlock b) {
        return new BlockView(b.getId(), b.getHostUserId(), b.getStartAt(), b.getEndAt(), b.getReason());
    }
}
