package com.college.staff;

import com.college.shared.domain.AppendOnlyEntity;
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
@Table(name = "staff_clearance_items")
public class ClearanceItem extends AppendOnlyEntity {

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;

    @Column(name = "kind", nullable = false)
    private String kind;

    @Column(name = "item", nullable = false)
    private String item;

    @Column(name = "owner_role", nullable = false)
    private String ownerRole;

    @Column(name = "status", nullable = false)
    private String status = "PENDING";

    @Column(name = "note")
    private String note;

    @Column(name = "done_by")
    private UUID doneBy;

    @Column(name = "done_at")
    private Instant doneAt;
}
