package com.college.timetable;

import com.college.academics.CourseOfferingRepository;
import com.college.shared.lookup.Lookups;
import com.college.timetable.TimetableDtos.SessionView;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Batch conversion of sessions into labelled views. */
@Component
public class SessionViews {

    private final Lookups lookups;
    private final CourseOfferingRepository offerings;

    public SessionViews(Lookups lookups, CourseOfferingRepository offerings) {
        this.lookups = lookups;
        this.offerings = offerings;
    }

    public List<SessionView> of(List<TeachingSession> list) {
        Set<UUID> staffIds = new HashSet<>();
        list.forEach(s -> {
            staffIds.add(s.getScheduledStaffId());
            staffIds.add(s.getAssignedStaffId());
        });
        Map<UUID, String> staff = lookups.staff(staffIds);
        Map<UUID, String> offeringLabels = new java.util.HashMap<>();
        Map<UUID, UUID> subjectOf = new java.util.HashMap<>();
        offerings.findByIdIn(list.stream().map(TeachingSession::getOfferingId).collect(java.util.stream.Collectors.toSet()))
                .forEach(o -> subjectOf.put(o.getId(), o.getSubjectId()));
        Map<UUID, String> subjects = lookups.subjects(subjectOf.values());
        subjectOf.forEach((o, s) -> offeringLabels.put(o, subjects.get(s)));
        Map<UUID, String> sections = lookups.sections(list.stream().map(TeachingSession::getSectionId).toList());
        Map<UUID, String> rooms = lookups.rooms(list.stream().map(TeachingSession::getRoomId).toList());
        Map<UUID, String> slots = lookups.slots(list.stream().map(TeachingSession::getSlotId).toList());
        return list.stream().map(s -> new SessionView(s.getId(), s.getOfferingId(), offeringLabels.get(s.getOfferingId()),
                s.getSectionId(), sections.get(s.getSectionId()), s.getSessionDate(), s.getSlotId(), slots.get(s.getSlotId()),
                s.getStartAt(), s.getEndAt(), s.getRoomId(), rooms.get(s.getRoomId()), s.getScheduledStaffId(),
                staff.get(s.getScheduledStaffId()), s.getAssignedStaffId(), staff.get(s.getAssignedStaffId()), s.getStatus(),
                s.getCancelReason(), s.getAttendanceStatus(), s.getOrigin(),
                !s.getScheduledStaffId().equals(s.getAssignedStaffId()))).toList();
    }

    public SessionView of(TeachingSession s) {
        return of(List.of(s)).get(0);
    }
}
