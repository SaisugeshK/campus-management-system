package com.college.resources;

import com.college.resources.ResourceService.*;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/resources")
public class ResourceController {

    private final ResourceService service;

    public ResourceController(ResourceService service) {
        this.service = service;
    }

    @GetMapping
    public List<Resource> resources(@RequestParam(defaultValue = "false") boolean includeInactive) {
        return service.resources(includeInactive);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Resource create(@Valid @RequestBody ResourceInput body) {
        return service.saveResource(null, body);
    }

    @PutMapping("/{id}")
    public Resource update(@PathVariable UUID id, @Valid @RequestBody ResourceInput body) {
        return service.saveResource(id, body);
    }

    @GetMapping("/{id}/bookings")
    public List<Booking> schedule(@PathVariable UUID id, @RequestParam Instant from, @RequestParam Instant to) {
        return service.schedule(id, from, to);
    }

    @GetMapping("/bookings/mine")
    public List<Booking> mine() {
        return service.mine();
    }

    @GetMapping("/bookings")
    public List<Booking> managed(@RequestParam(required = false) String status) {
        return service.managed(status);
    }

    @PostMapping("/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    public Booking book(@Valid @RequestBody BookingInput body) {
        return service.book(body);
    }

    @PostMapping("/bookings/{id}/cancel")
    public Booking cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }
}
