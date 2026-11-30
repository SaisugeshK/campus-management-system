package com.college.hostel;

import com.college.hostel.HostelService.*;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hostel")
public class HostelController {

    private final HostelService service;

    public HostelController(HostelService service) {
        this.service = service;
    }

    @GetMapping("/blocks")
    public List<Block> blocks() {
        return service.blocks();
    }

    @PostMapping("/blocks")
    @ResponseStatus(HttpStatus.CREATED)
    public Block createBlock(@Valid @RequestBody BlockInput body) {
        return service.saveBlock(null, body);
    }

    @PutMapping("/blocks/{id}")
    public Block updateBlock(@PathVariable UUID id, @Valid @RequestBody BlockInput body) {
        return service.saveBlock(id, body);
    }

    @PostMapping("/blocks/{id}/rooms")
    public Block addRoom(@PathVariable UUID id, @Valid @RequestBody RoomInput body) {
        return service.saveRoom(id, null, body);
    }

    @PutMapping("/blocks/{id}/rooms/{roomId}")
    public Block updateRoom(@PathVariable UUID id, @PathVariable UUID roomId, @Valid @RequestBody RoomInput body) {
        return service.saveRoom(id, roomId, body);
    }

    @GetMapping("/allocations")
    public List<Allocation> allocations(@RequestParam(required = false) UUID blockId) {
        return service.allocations(blockId);
    }

    @PostMapping("/allocations")
    @ResponseStatus(HttpStatus.CREATED)
    public Allocation allocate(@Valid @RequestBody AllocateInput body) {
        return service.allocate(body);
    }

    @PostMapping("/allocations/{id}/check-out")
    public Allocation checkOut(@PathVariable UUID id, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return service.checkOut(id, toDate);
    }

    @GetMapping("/me")
    public MyHostel mine() {
        return service.mine();
    }

    @PostMapping("/maintenance")
    @ResponseStatus(HttpStatus.CREATED)
    public Maintenance report(@Valid @RequestBody MaintenanceInput body) {
        return service.report(body);
    }

    @GetMapping("/maintenance")
    public List<Maintenance> maintenance(@RequestParam(defaultValue = "true") boolean openOnly) {
        return service.maintenanceList(openOnly);
    }

    @PutMapping("/maintenance/{id}")
    public Maintenance update(@PathVariable UUID id, @Valid @RequestBody MaintenanceUpdate body) {
        return service.updateMaintenance(id, body);
    }
}
