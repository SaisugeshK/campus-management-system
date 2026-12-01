package com.college.alumni;

import com.college.alumni.AlumniService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
@RequestMapping("/api/v1/alumni")
public class AlumniController {

    private final AlumniService service;

    public AlumniController(AlumniService service) {
        this.service = service;
    }

    /** The signed-in graduate's profile, or 204 when the user is not (yet) an alumnus. */
    @GetMapping("/me")
    public ResponseEntity<Profile> mine() {
        return service.isAlumnus() ? ResponseEntity.ok(service.mine()) : ResponseEntity.noContent().build();
    }

    @PutMapping("/me")
    public Profile update(@Valid @RequestBody ProfileInput body) {
        return service.updateMine(body);
    }

    @PostMapping("/profiles")
    @ResponseStatus(HttpStatus.CREATED)
    public Profile add(@Valid @RequestBody ManualProfileInput body) {
        return service.addManual(body);
    }

    @GetMapping("/directory")
    public List<Profile> directory(@RequestParam(required = false) String q, @RequestParam(required = false) Integer year,
                                   @RequestParam(defaultValue = "false") boolean mentors) {
        return service.directory(q, year, mentors);
    }

    @GetMapping("/events")
    public List<Event> events() {
        return service.events();
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.CREATED)
    public Event createEvent(@Valid @RequestBody EventInput body) {
        return service.createEvent(body);
    }

    @PostMapping("/events/{id}/rsvp")
    public Event rsvp(@PathVariable UUID id, @Valid @RequestBody RsvpInput body) {
        return service.rsvp(id, body);
    }

    @GetMapping("/mentoring")
    public List<MentoringRequest> mentoring() {
        return service.mentoringRequests();
    }

    @PostMapping("/mentoring")
    @ResponseStatus(HttpStatus.CREATED)
    public MentoringRequest requestMentoring(@Valid @RequestBody MentoringInput body) {
        return service.requestMentoring(body);
    }

    @PostMapping("/mentoring/{id}/decision")
    public MentoringRequest decide(@PathVariable UUID id, @Valid @RequestBody MentoringDecision body) {
        return service.decideMentoring(id, body);
    }
}
