package com.college.activities;

import com.college.activities.ActivityService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ActivityController {

    public record StatusBody(@NotBlank String status) {
    }

    private final ActivityService service;

    public ActivityController(ActivityService service) {
        this.service = service;
    }

    @GetMapping("/clubs")
    public List<Club> clubs() {
        return service.clubs();
    }

    @PostMapping("/clubs")
    @ResponseStatus(HttpStatus.CREATED)
    public Club createClub(@Valid @RequestBody ClubInput body) {
        return service.saveClub(null, body);
    }

    @PutMapping("/clubs/{id}")
    public Club updateClub(@PathVariable UUID id, @Valid @RequestBody ClubInput body) {
        return service.saveClub(id, body);
    }

    @PostMapping("/clubs/{id}/members")
    public Club join(@PathVariable UUID id) {
        return service.join(id);
    }

    @DeleteMapping("/clubs/{id}/members/me")
    public Club leave(@PathVariable UUID id) {
        return service.leave(id);
    }

    @GetMapping("/clubs/{id}/members")
    public List<Member> members(@PathVariable UUID id) {
        return service.members(id);
    }

    @GetMapping("/activities")
    public List<Event> events(@RequestParam(defaultValue = "false") boolean includePast) {
        return service.events(includePast);
    }

    @PostMapping("/activities")
    @ResponseStatus(HttpStatus.CREATED)
    public Event createEvent(@Valid @RequestBody EventInput body) {
        return service.saveEvent(null, body);
    }

    @GetMapping("/activities/{id}")
    public Event event(@PathVariable UUID id) {
        return service.eventDetail(id);
    }

    @PutMapping("/activities/{id}")
    public Event updateEvent(@PathVariable UUID id, @Valid @RequestBody EventInput body) {
        return service.saveEvent(id, body);
    }

    @PostMapping("/activities/{id}/register")
    public Event register(@PathVariable UUID id) {
        return service.register(id);
    }

    @DeleteMapping("/activities/{id}/register")
    public Event cancel(@PathVariable UUID id) {
        return service.cancelRegistration(id);
    }

    @GetMapping("/activities/{id}/registrations")
    public List<Registration> registrations(@PathVariable UUID id) {
        return service.registrations(id);
    }

    @PostMapping("/activities/{id}/status")
    public Event status(@PathVariable UUID id, @Valid @RequestBody StatusBody body) {
        return service.setStatus(id, body.status());
    }

    @PostMapping("/activities/{id}/complete")
    public Event complete(@PathVariable UUID id, @Valid @RequestBody AttendanceInput body) {
        return service.complete(id, body);
    }

    @GetMapping("/activities/{id}/certificate")
    public CertificateView certificate(@PathVariable UUID id) {
        return service.certificate(id);
    }

    @GetMapping("/public/activity-certificates/{code}")
    public PublicCertificate verify(@PathVariable String code) {
        return service.verify(code);
    }
}
