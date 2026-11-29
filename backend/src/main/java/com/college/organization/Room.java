package com.college.organization;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "rooms")
public class Room extends BaseEntity {

    @Column(name = "campus_id")
    private UUID campusId;

    @Column(name = "code")
    private String code;

    @Column(name = "name")
    private String name;

    @Column(name = "room_type")
    private String roomType = "CLASSROOM";

    @Column(name = "capacity")
    private int capacity = 60;

    @Column(name = "bookable")
    private boolean bookable;

    @Column(name = "active")
    private boolean active = true;
}
