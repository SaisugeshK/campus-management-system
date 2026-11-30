package com.college.visitors;

import com.college.visitors.VisitorService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class VisitorController {

    private final VisitorService service;

    public VisitorController(VisitorService service) {
        this.service = service;
    }

    @GetMapping("/visitors")
    public List<Visitor> visitors(@RequestParam(required = false) String scope) {
        return service.list(scope);
    }

    @PostMapping("/visitors")
    @ResponseStatus(HttpStatus.CREATED)
    public Visitor register(@Valid @RequestBody VisitorInput body) {
        return service.register(body);
    }

    @PostMapping("/visitors/{id}/hostel-decision")
    public Visitor hostelDecision(@PathVariable UUID id, @Valid @RequestBody DecisionInput body) {
        return service.decideHostelVisit(id, body);
    }

    @PostMapping("/visitors/{id}/check-in")
    public Visitor checkIn(@PathVariable UUID id, @Valid @RequestBody CheckInInput body) {
        return service.checkIn(id, body);
    }

    @PostMapping("/visitors/{id}/check-out")
    public Visitor checkOut(@PathVariable UUID id) {
        return service.checkOut(id);
    }

    @PostMapping("/visitors/{id}/cancel")
    public Visitor cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    @GetMapping("/gate-passes")
    public List<GatePass> passes(@RequestParam(required = false) String scope) {
        return service.passes(scope);
    }

    @PostMapping("/gate-passes")
    @ResponseStatus(HttpStatus.CREATED)
    public GatePass request(@Valid @RequestBody GatePassInput body) {
        return service.requestPass(body);
    }

    @PostMapping("/gate-passes/{id}/decision")
    public GatePass decide(@PathVariable UUID id, @Valid @RequestBody DecisionInput body) {
        return service.decide(id, body);
    }

    @PostMapping("/gate-passes/{id}/exit")
    public GatePass exit(@PathVariable UUID id) {
        return service.exit(id);
    }

    @PostMapping("/gate-passes/{id}/return")
    public GatePass returned(@PathVariable UUID id) {
        return service.returned(id);
    }
}
