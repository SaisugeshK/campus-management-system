package com.college.timetable;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "timetable_entries")
public class TimetableEntry extends AppendOnlyEntity {

    @Column(name = "version_id", nullable = false)
    private UUID versionId;

    @Column(name = "day_of_week", nullable = false)
    private int dayOfWeek;

    @Column(name = "slot_id", nullable = false)
    private UUID slotId;

    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;

    @Column(name = "room_id")
    private UUID roomId;

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;
}
