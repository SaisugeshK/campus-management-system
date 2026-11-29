package com.college.timetable;

import com.college.academics.CourseOffering;
import com.college.academics.CourseOfferingRepository;
import com.college.organization.CalendarDayRepository;
import com.college.organization.OrganizationService;
import com.college.organization.Room;
import com.college.organization.Term;
import com.college.organization.TermRepository;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.timetable.TimetableDtos.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Versioned section timetables with conflict detection, publishing and generation of concrete teaching sessions.
 * Publishing is serialized per term with a row lock so concurrent publications cannot double-book faculty or rooms.
 */
@Service
@Transactional
public class TimetableService {

    private final TimetableVersionRepository versions;
    private final TimetableEntryRepository entries;
    private final TimeSlotRepository slots;
    private final TeachingSessionRepository sessions;
    private final CourseOfferingRepository offerings;
    private final TermRepository terms;
    private final CalendarDayRepository calendar;
    private final OrganizationService org;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public TimetableService(TimetableVersionRepository versions, TimetableEntryRepository entries, TimeSlotRepository slots,
                            TeachingSessionRepository sessions, CourseOfferingRepository offerings, TermRepository terms,
                            CalendarDayRepository calendar, OrganizationService org, CurrentUser currentUser, AuditService audit,
                            Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.versions = versions;
        this.entries = entries;
        this.slots = slots;
        this.sessions = sessions;
        this.offerings = offerings;
        this.terms = terms;
        this.calendar = calendar;
        this.org = org;
        this.currentUser = currentUser;
        this.audit = audit;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ------------------------------------------------------------------ access

    public boolean canManageSection(AuthContext ctx, UUID sectionId) {
        return ctx.hasInDepartment("timetable.manage", org.departmentOfSection(sectionId));
    }

    private void requireManage(UUID sectionId) {
        if (!canManageSection(currentUser.get(), sectionId)) throw ApiException.forbidden("Only the department's timetable managers can change this");
    }

    @Transactional(readOnly = true)
    public List<SlotView> slots() {
        return slots.findAllByOrderBySeq().stream()
                .map(s -> new SlotView(s.getId(), s.getSeq(), s.getName(), s.getStartTime(), s.getEndTime(), s.getSlotType())).toList();
    }

    // ------------------------------------------------------------------ versions

    @Transactional(readOnly = true)
    public List<VersionView> versions(UUID termId, UUID sectionId) {
        currentUser.get();
        return versions.findByTermIdAndSectionIdOrderByVersionNoDesc(termId, sectionId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public VersionDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        TimetableVersion v = version(id);
        return new VersionDetail(view(v), entryViews(entries.findByVersionId(id)), conflicts(v), canManageSection(ctx, v.getSectionId()));
    }

    /** The published timetable of a section in a term (empty detail when none). */
    @Transactional(readOnly = true)
    public VersionDetail published(UUID termId, UUID sectionId) {
        return versions.findByTermIdAndSectionIdAndStatus(termId, sectionId, "PUBLISHED").map(v -> detail(v.getId()))
                .orElseThrow(() -> ApiException.notFound("Published timetable"));
    }

    public VersionDetail createVersion(NewVersionRequest req) {
        requireManage(req.sectionId());
        Term term = terms.findById(req.termId()).orElseThrow(() -> ApiException.notFound("Term"));
        if (req.effectiveFrom().isBefore(term.getStartDate()) || req.effectiveFrom().isAfter(term.getEndDate())) {
            throw ApiException.badRequest("outside_term", "Effective date must fall within the term");
        }
        List<TimetableVersion> existing = versions.findByTermIdAndSectionIdOrderByVersionNoDesc(req.termId(), req.sectionId());
        if (existing.stream().anyMatch(v -> "DRAFT".equals(v.getStatus()))) {
            throw ApiException.rule("draft_exists", "A draft already exists for this section; edit or discard it");
        }
        TimetableVersion v = new TimetableVersion();
        v.setTermId(req.termId());
        v.setSectionId(req.sectionId());
        v.setVersionNo(existing.isEmpty() ? 1 : existing.get(0).getVersionNo() + 1);
        v.setEffectiveFrom(req.effectiveFrom());
        v.setNote(req.note());
        v = versions.save(v);
        if (Boolean.TRUE.equals(req.copyFromPublished())) {
            UUID newId = v.getId();
            versions.findByTermIdAndSectionIdAndStatus(req.termId(), req.sectionId(), "PUBLISHED").ifPresent(pub -> {
                for (TimetableEntry e : entries.findByVersionId(pub.getId())) {
                    TimetableEntry c = new TimetableEntry();
                    c.setVersionId(newId);
                    c.setDayOfWeek(e.getDayOfWeek());
                    c.setSlotId(e.getSlotId());
                    c.setOfferingId(e.getOfferingId());
                    c.setRoomId(e.getRoomId());
                    c.setStaffId(e.getStaffId());
                    entries.save(c);
                }
            });
        }
        audit.record("timetable.create", "TimetableVersion", v.getId(), "Version " + v.getVersionNo());
        return detail(v.getId());
    }

    public VersionDetail setEntry(UUID versionId, EntryRequest req) {
        TimetableVersion v = draft(versionId);
        TimeSlot slot = slots.findById(req.slotId()).orElseThrow(() -> ApiException.notFound("Slot"));
        if (!"CLASS".equals(slot.getSlotType())) throw ApiException.badRequest("not_class_slot", slot.getName() + " is not a teaching slot");
        CourseOffering o = offerings.findById(req.offeringId()).orElseThrow(() -> ApiException.notFound("Offering"));
        if (!o.getSectionId().equals(v.getSectionId()) || !o.getTermId().equals(v.getTermId())) {
            throw ApiException.badRequest("offering_mismatch", "Offering belongs to another section or term");
        }
        if (req.roomId() != null) {
            Room room = org.room(req.roomId());
            if (!room.isActive()) throw ApiException.rule("room_inactive", "Room is not in use");
        }
        List<Conflict> clashes = clashes(v, req.dayOfWeek(), req.slotId(), o.getStaffId(), req.roomId());
        if (!clashes.isEmpty()) {
            throw ApiException.conflict("timetable_conflict", clashes.get(0).detail());
        }
        TimetableEntry e = entries.findByVersionId(versionId).stream()
                .filter(x -> x.getDayOfWeek() == req.dayOfWeek() && x.getSlotId().equals(req.slotId())).findFirst()
                .orElseGet(TimetableEntry::new);
        e.setVersionId(versionId);
        e.setDayOfWeek(req.dayOfWeek());
        e.setSlotId(req.slotId());
        e.setOfferingId(o.getId());
        e.setRoomId(req.roomId());
        e.setStaffId(o.getStaffId());
        entries.save(e);
        return detail(versionId);
    }

    public VersionDetail removeEntry(UUID versionId, UUID entryId) {
        draft(versionId);
        TimetableEntry e = entries.findById(entryId).filter(x -> x.getVersionId().equals(versionId))
                .orElseThrow(() -> ApiException.notFound("Entry"));
        entries.delete(e);
        return detail(versionId);
    }

    public void discard(UUID versionId) {
        TimetableVersion v = draft(versionId);
        entries.deleteAll(entries.findByVersionId(versionId));
        versions.delete(v);
        audit.record("timetable.discard", "TimetableVersion", versionId, "Draft discarded");
    }

    /**
     * Publishes a draft: re-checks conflicts against every other published timetable of the term under a term lock,
     * archives the previous version and regenerates future sessions from the effective date.
     */
    public VersionDetail publish(UUID versionId) {
        TimetableVersion v = draft(versionId);
        jdbc.query("select id from terms where id = ? for update", rs -> {
        }, v.getTermId());
        List<Conflict> conflicts = conflicts(v);
        if (!conflicts.isEmpty()) {
            throw ApiException.conflict("timetable_conflict", conflicts.size() + " conflict(s): " + conflicts.get(0).detail());
        }
        if (entries.findByVersionId(versionId).isEmpty()) throw ApiException.rule("empty_timetable", "Add classes before publishing");
        versions.findByTermIdAndSectionIdAndStatus(v.getTermId(), v.getSectionId(), "PUBLISHED").ifPresent(old -> {
            old.setStatus("ARCHIVED");
            versions.saveAndFlush(old);
        });
        v.setStatus("PUBLISHED");
        v.setPublishedAt(Instant.now());
        v.setPublishedBy(currentUser.id());
        versions.saveAndFlush(v);
        Term term = terms.findById(v.getTermId()).orElseThrow();
        LocalDate today = LocalDate.now(props.zone());
        LocalDate from = v.getEffectiveFrom().isAfter(today) ? v.getEffectiveFrom() : today;
        int removed = removeRegenerableSessions(v.getSectionId(), from);
        int created = generateSessions(v, from, term.getEndDate());
        audit.record("timetable.publish", "TimetableVersion", versionId, "Published v" + v.getVersionNo(),
                Map.of("sessionsCreated", created, "sessionsReplaced", removed));
        return detail(versionId);
    }

    /** Removes future sessions that can safely be regenerated (no attendance, coverage or manual changes). */
    private int removeRegenerableSessions(UUID sectionId, LocalDate from) {
        return jdbc.update("""
                delete from teaching_sessions s where s.section_id = ? and s.session_date >= ? and s.origin = 'TIMETABLE'
                  and s.status = 'SCHEDULED' and s.attendance_status = 'NOT_TAKEN' and s.assigned_staff_id = s.scheduled_staff_id
                  and not exists (select 1 from coverage_assignments c where c.session_id = s.id)
                  and not exists (select 1 from session_swaps w where w.session_a_id = s.id or w.session_b_id = s.id)
                  and not exists (select 1 from attendance_records r where r.session_id = s.id)
                """, sectionId, from);
    }

    /** Creates missing sessions for the published version between the dates, skipping Sundays and holidays. */
    public int generateSessions(TimetableVersion v, LocalDate from, LocalDate to) {
        List<TimetableEntry> list = entries.findByVersionId(v.getId());
        Map<UUID, TimeSlot> slotMap = new HashMap<>();
        slots.findAll().forEach(s -> slotMap.put(s.getId(), s));
        Set<String> existing = new HashSet<>();
        jdbc.query("select offering_id, session_date, slot_id from teaching_sessions where section_id = ? and session_date between ? and ? and status <> 'CANCELLED'",
                rs -> {
                    existing.add(rs.getObject(1) + "|" + rs.getDate(2).toLocalDate() + "|" + rs.getObject(3));
                }, v.getSectionId(), from, to);
        Set<LocalDate> holidays = new HashSet<>();
        calendar.findByDayBetweenOrderByDay(from, to).stream().filter(c -> "HOLIDAY".equals(c.getDayType()) && c.getCampusId() == null)
                .forEach(c -> holidays.add(c.getDay()));
        List<TeachingSession> batch = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.SUNDAY || holidays.contains(d)) continue;
            int dow = d.getDayOfWeek().getValue();
            for (TimetableEntry e : list) {
                if (e.getDayOfWeek() != dow) continue;
                if (!existing.add(e.getOfferingId() + "|" + d + "|" + e.getSlotId())) continue;
                TimeSlot slot = slotMap.get(e.getSlotId());
                TeachingSession s = new TeachingSession();
                s.setOfferingId(e.getOfferingId());
                s.setSectionId(v.getSectionId());
                s.setSessionDate(d);
                s.setSlotId(e.getSlotId());
                s.setStartAt(d.atTime(slot.getStartTime()).atZone(props.zone()).toInstant());
                s.setEndAt(d.atTime(slot.getEndTime()).atZone(props.zone()).toInstant());
                s.setRoomId(e.getRoomId());
                s.setScheduledStaffId(e.getStaffId());
                s.setAssignedStaffId(e.getStaffId());
                s.setTimetableEntryId(e.getId());
                batch.add(s);
            }
        }
        sessions.saveAll(batch);
        return batch.size();
    }

    // ------------------------------------------------------------------ conflicts

    /** All conflicts of a version: against other published timetables in the same term (faculty and room). */
    public List<Conflict> conflicts(TimetableVersion v) {
        List<Conflict> out = new ArrayList<>();
        for (TimetableEntry e : entries.findByVersionId(v.getId())) {
            out.addAll(clashes(v, e.getDayOfWeek(), e.getSlotId(), e.getStaffId(), e.getRoomId()));
        }
        return out;
    }

    private List<Conflict> clashes(TimetableVersion v, int day, UUID slotId, UUID staffId, UUID roomId) {
        List<Conflict> out = new ArrayList<>();
        UUID otherPublishedOfSameSection = versions.findByTermIdAndSectionIdAndStatus(v.getTermId(), v.getSectionId(), "PUBLISHED")
                .map(TimetableVersion::getId).orElse(v.getId());
        for (TimetableEntry other : entries.findPublishedAt(v.getTermId(), day, slotId, v.getId())) {
            if (other.getVersionId().equals(otherPublishedOfSameSection)) continue; // being replaced by this draft
            String when = DayOfWeek.of(day) + " " + lookups.slots(List.of(slotId)).get(slotId);
            if (other.getStaffId().equals(staffId)) {
                out.add(new Conflict("FACULTY", day, slotId, lookups.staff(List.of(staffId)).get(staffId) + " already teaches "
                        + lookups.offerings(List.of(other.getOfferingId())).get(other.getOfferingId()) + " on " + when));
            }
            if (roomId != null && roomId.equals(other.getRoomId())) {
                out.add(new Conflict("ROOM", day, slotId, "Room " + lookups.rooms(List.of(roomId)).get(roomId) + " is taken on " + when
                        + " by " + lookups.offerings(List.of(other.getOfferingId())).get(other.getOfferingId())));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private TimetableVersion version(UUID id) {
        return versions.findById(id).orElseThrow(() -> ApiException.notFound("Timetable"));
    }

    private TimetableVersion draft(UUID id) {
        TimetableVersion v = version(id);
        requireManage(v.getSectionId());
        if (!"DRAFT".equals(v.getStatus())) throw ApiException.rule("not_draft", "Only draft timetables can be edited");
        return v;
    }

    private VersionView view(TimetableVersion v) {
        return new VersionView(v.getId(), v.getTermId(), v.getSectionId(), lookups.sections(List.of(v.getSectionId())).get(v.getSectionId()),
                v.getVersionNo(), v.getStatus(), v.getEffectiveFrom(), v.getPublishedAt(), v.getNote(), entries.findByVersionId(v.getId()).size());
    }

    private List<EntryView> entryViews(List<TimetableEntry> list) {
        Map<UUID, String> offeringLabels = lookups.offerings(list.stream().map(TimetableEntry::getOfferingId).toList());
        Map<UUID, String> rooms = lookups.rooms(list.stream().map(TimetableEntry::getRoomId).toList());
        Map<UUID, String> staff = lookups.staff(list.stream().map(TimetableEntry::getStaffId).toList());
        return list.stream().map(e -> new EntryView(e.getId(), e.getDayOfWeek(), e.getSlotId(), e.getOfferingId(),
                offeringLabels.get(e.getOfferingId()), e.getRoomId(), rooms.get(e.getRoomId()), e.getStaffId(), staff.get(e.getStaffId()))).toList();
    }
}
