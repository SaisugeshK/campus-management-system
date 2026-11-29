package com.college.appointments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface RecurrenceSeriesRepository extends JpaRepository<RecurrenceSeries, UUID> {
}
