package com.college.events;

import com.college.events.EventService.*;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService events;

    public EventController(EventService events) {
        this.events = events;
    }

    @GetMapping
    public List<EventView> calendar(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return events.calendar(from, to);
    }

    @GetMapping("/mine")
    public List<EventView> mine() {
        return events.myTrips();
    }

    @GetMapping("/{id}")
    public EventDetail get(@PathVariable UUID id) {
        return events.detail(id);
    }

    @PostMapping("/{id}/participants")
    public EventDetail add(@PathVariable UUID id, @RequestBody AddParticipantsInput body) {
        return events.addParticipants(id, body);
    }

    @DeleteMapping("/{id}/participants/{participantId}")
    public EventDetail remove(@PathVariable UUID id, @PathVariable UUID participantId) {
        return events.removeParticipant(id, participantId);
    }

    @PostMapping("/{id}/consent")
    public EventView consent(@PathVariable UUID id, @Valid @RequestBody ConsentInput body) {
        return events.consent(id, body);
    }

    @PostMapping("/{id}/cancel")
    public EventView cancel(@PathVariable UUID id, @Valid @RequestBody CancelInput body) {
        return events.cancel(id, body);
    }
}
