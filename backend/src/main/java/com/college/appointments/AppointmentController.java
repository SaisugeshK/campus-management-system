package com.college.appointments;

import com.college.appointments.AppointmentDtos.*;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/appointments")
public class AppointmentController {

    private final AppointmentService service;

    public AppointmentController(AppointmentService service) {
        this.service = service;
    }

    @GetMapping("/calendars")
    public List<CalendarView> calendars() {
        return service.calendars();
    }

    @GetMapping("/hosts")
    public List<HostView> hosts(@RequestParam(required = false) String q) {
        return service.hosts(q);
    }

    @GetMapping("/hosts/{hostId}/slots")
    public List<SlotView> slots(@PathVariable UUID hostId,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.slots(hostId, from, to);
    }

    @GetMapping("/availability")
    public List<AvailabilityView> availability(@RequestParam UUID hostId) {
        return service.availability(hostId);
    }

    @PostMapping("/availability")
    @ResponseStatus(HttpStatus.CREATED)
    public AvailabilityView createAvailability(@Valid @RequestBody AvailabilityInput body) {
        return service.saveAvailability(null, body);
    }

    @PutMapping("/availability/{id}")
    public AvailabilityView updateAvailability(@PathVariable UUID id, @Valid @RequestBody AvailabilityInput body) {
        return service.saveAvailability(id, body);
    }

    @DeleteMapping("/availability/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivateAvailability(@PathVariable UUID id) {
        service.deactivateAvailability(id);
    }

    @GetMapping("/blocks")
    public List<BlockView> blocks(@RequestParam UUID hostId, @RequestParam(required = false) Instant from,
                                  @RequestParam(required = false) Instant to) {
        return service.blocks(hostId, from, to);
    }

    @PostMapping("/blocks")
    @ResponseStatus(HttpStatus.CREATED)
    public BlockView addBlock(@Valid @RequestBody BlockInput body) {
        return service.addBlock(body);
    }

    @DeleteMapping("/blocks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeBlock(@PathVariable UUID id) {
        service.removeBlock(id);
    }

    @GetMapping
    public List<AppointmentSummary> list(@RequestParam(required = false) Instant from,
                                         @RequestParam(required = false) Instant to,
                                         @RequestParam(required = false) UUID hostId) {
        return service.list(from, to, hostId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentDetail book(@Valid @RequestBody BookingInput body) {
        return service.book(body);
    }

    @GetMapping("/actions/mine")
    public List<ActionItemView> myActions() {
        return service.myActions();
    }

    @PutMapping("/actions/{actionId}")
    public ActionItemView updateAction(@PathVariable UUID actionId, @Valid @RequestBody ActionItemUpdate body) {
        return service.updateAction(actionId, body);
    }

    @GetMapping("/{id}")
    public AppointmentDetail get(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping("/{id}/decision")
    public AppointmentDetail decide(@PathVariable UUID id, @Valid @RequestBody DecisionInput body) {
        return service.decide(id, body);
    }

    @PostMapping("/{id}/propose")
    public AppointmentDetail propose(@PathVariable UUID id, @Valid @RequestBody ProposalInput body) {
        return service.propose(id, body);
    }

    @PostMapping("/{id}/proposal-response")
    public AppointmentDetail respondToProposal(@PathVariable UUID id, @Valid @RequestBody ProposalResponseInput body) {
        return service.respondToProposal(id, body);
    }

    @PostMapping("/{id}/cancel")
    public AppointmentDetail cancel(@PathVariable UUID id, @Valid @RequestBody CancelInput body) {
        return service.cancel(id, body);
    }

    @PostMapping("/{id}/outcome")
    public AppointmentDetail outcome(@PathVariable UUID id, @Valid @RequestBody OutcomeInput body) {
        return service.recordOutcome(id, body);
    }

    @PostMapping("/{id}/rsvp")
    public AppointmentDetail rsvp(@PathVariable UUID id, @Valid @RequestBody ParticipantResponseInput body) {
        return service.respondAsParticipant(id, body);
    }

    @PostMapping("/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public NoteView addNote(@PathVariable UUID id, @Valid @RequestBody NoteInput body) {
        return service.addNote(id, body);
    }

    @PostMapping("/{id}/actions")
    @ResponseStatus(HttpStatus.CREATED)
    public ActionItemView addAction(@PathVariable UUID id, @Valid @RequestBody ActionItemInput body) {
        return service.addAction(id, body);
    }
}
