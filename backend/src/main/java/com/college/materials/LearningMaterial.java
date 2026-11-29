package com.college.materials;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "learning_materials")
public class LearningMaterial extends BaseEntity {

    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description")
    private String description;

    @Column(name = "kind", nullable = false)
    private String kind = "NOTE";

    @Column(name = "url")
    private String url;

    @Column(name = "unit_no")
    private Integer unitNo;

    @Column(name = "published", nullable = false)
    private boolean published;

    @Column(name = "visible_from")
    private Instant visibleFrom;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    public boolean visibleToStudents(Instant now) {
        return published && (visibleFrom == null || !visibleFrom.isAfter(now));
    }
}
