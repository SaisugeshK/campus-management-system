package com.college.services;

import com.college.services.StudentServicesService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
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
@RequestMapping("/api/v1/services")
public class StudentServicesController {

    private final StudentServicesService service;

    public StudentServicesController(StudentServicesService service) {
        this.service = service;
    }

    @GetMapping("/tickets")
    public List<Ticket> tickets(@RequestParam(defaultValue = "false") boolean all, @RequestParam(required = false) String status) {
        return service.tickets(all, status);
    }

    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    public Ticket raiseTicket(@Valid @RequestBody TicketInput body) {
        return service.raiseTicket(body);
    }

    @GetMapping("/tickets/{id}")
    public Ticket ticket(@PathVariable UUID id) {
        return service.ticketDetail(id);
    }

    @PutMapping("/tickets/{id}")
    public Ticket updateTicket(@PathVariable UUID id, @Valid @RequestBody TicketUpdate body) {
        return service.updateTicket(id, body);
    }

    @GetMapping("/grievances")
    public List<Grievance> grievances(@RequestParam(defaultValue = "false") boolean handle) {
        return service.grievances(handle);
    }

    @PostMapping("/grievances")
    @ResponseStatus(HttpStatus.CREATED)
    public Grievance raiseGrievance(@Valid @RequestBody GrievanceInput body) {
        return service.raiseGrievance(body);
    }

    @PutMapping("/grievances/{id}")
    public Grievance decideGrievance(@PathVariable UUID id, @Valid @RequestBody GrievanceDecision body) {
        return service.decideGrievance(id, body);
    }

    @GetMapping("/lost-found")
    public List<LostFound> lostFound() {
        return service.lostFound();
    }

    @PostMapping("/lost-found")
    @ResponseStatus(HttpStatus.CREATED)
    public LostFound report(@Valid @RequestBody LostFoundInput body) {
        return service.reportLostFound(body);
    }

    @PutMapping("/lost-found/{id}")
    public LostFound updateLostFound(@PathVariable UUID id, @Valid @RequestBody LostFoundUpdate body) {
        return service.updateLostFound(id, body);
    }

    @GetMapping("/discipline")
    public List<Discipline> discipline(@RequestParam(required = false) UUID studentId) {
        return service.discipline(studentId);
    }

    @GetMapping("/discipline/me")
    public List<Discipline> myDiscipline() {
        return service.myDiscipline();
    }

    @PostMapping("/discipline")
    @ResponseStatus(HttpStatus.CREATED)
    public Discipline record(@Valid @RequestBody DisciplineInput body) {
        return service.recordDiscipline(body);
    }

    @PostMapping("/discipline/{id}/close")
    public Discipline close(@PathVariable UUID id) {
        return service.closeDiscipline(id);
    }

    @GetMapping("/clearances")
    public List<Clearance> clearances(@RequestParam(defaultValue = "true") boolean mine) {
        return service.clearances(mine);
    }

    @PostMapping("/clearances")
    @ResponseStatus(HttpStatus.CREATED)
    public Clearance requestClearance(@Valid @RequestBody ClearanceInput body) {
        return service.requestClearance(body);
    }

    @PostMapping("/clearances/{id}/complete")
    public Clearance complete(@PathVariable UUID id) {
        return service.completeClearance(id);
    }
}
