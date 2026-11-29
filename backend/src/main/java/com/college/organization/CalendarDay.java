package com.college.organization;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "calendar_days")
public class CalendarDay extends BaseEntity {

    @Column(name = "day")
    private LocalDate day;

    @Column(name = "day_type")
    private String dayType;

    @Column(name = "title")
    private String title;

    @Column(name = "campus_id")
    private UUID campusId;
}
