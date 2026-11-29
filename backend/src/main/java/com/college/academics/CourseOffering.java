package com.college.academics;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** A subject taught to one section in one term by an allocated faculty member. */
@Getter
@Setter
@Entity
@Table(name = "course_offerings")
public class CourseOffering extends BaseEntity {

    @Column(name = "term_id", nullable = false)
    private UUID termId;

    @Column(name = "subject_id", nullable = false)
    private UUID subjectId;

    @Column(name = "section_id", nullable = false)
    private UUID sectionId;

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;

    @Column(name = "elective", nullable = false)
    private boolean elective;

    @Column(name = "status", nullable = false)
    private String status = "ACTIVE";
}
