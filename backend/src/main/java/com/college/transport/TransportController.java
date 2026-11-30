package com.college.transport;

import com.college.transport.TransportService.*;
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
@RequestMapping("/api/v1/transport")
public class TransportController {

    private final TransportService service;

    public TransportController(TransportService service) {
        this.service = service;
    }

    @GetMapping("/vehicles")
    public List<Vehicle> vehicles() {
        return service.vehicles();
    }

    @PostMapping("/vehicles")
    @ResponseStatus(HttpStatus.CREATED)
    public Vehicle createVehicle(@Valid @RequestBody VehicleInput body) {
        return service.saveVehicle(null, body);
    }

    @PutMapping("/vehicles/{id}")
    public Vehicle updateVehicle(@PathVariable UUID id, @Valid @RequestBody VehicleInput body) {
        return service.saveVehicle(id, body);
    }

    @GetMapping("/vehicles/{id}/maintenance")
    public List<Maintenance> maintenance(@PathVariable UUID id) {
        return service.maintenance(id);
    }

    @PostMapping("/vehicles/{id}/maintenance")
    public Vehicle addMaintenance(@PathVariable UUID id, @Valid @RequestBody MaintenanceInput body) {
        return service.addMaintenance(id, body);
    }

    @GetMapping("/drivers")
    public List<Driver> drivers() {
        return service.drivers();
    }

    @PostMapping("/drivers")
    public Driver saveDriver(@Valid @RequestBody DriverInput body) {
        return service.saveDriver(body);
    }

    @GetMapping("/routes")
    public List<Route> routes() {
        return service.routes();
    }

    @PostMapping("/routes")
    @ResponseStatus(HttpStatus.CREATED)
    public Route createRoute(@Valid @RequestBody RouteInput body) {
        return service.saveRoute(null, body);
    }

    @GetMapping("/routes/{id}")
    public Route route(@PathVariable UUID id) {
        return service.routeDetail(id);
    }

    @PutMapping("/routes/{id}")
    public Route updateRoute(@PathVariable UUID id, @Valid @RequestBody RouteInput body) {
        return service.saveRoute(id, body);
    }

    @GetMapping("/allocations")
    public List<Allocation> allocations(@RequestParam(required = false) UUID routeId) {
        return service.allocations(routeId);
    }

    @PostMapping("/allocations")
    @ResponseStatus(HttpStatus.CREATED)
    public Allocation allocate(@Valid @RequestBody AllocateInput body) {
        return service.allocate(body);
    }

    @PostMapping("/allocations/{id}/end")
    public Allocation end(@PathVariable UUID id, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return service.endAllocation(id, toDate);
    }

    @GetMapping("/me")
    public MyTransport mine() {
        return service.mine();
    }

    @GetMapping("/driver/today")
    public List<Trip> driverToday() {
        return service.driverToday();
    }

    @PostMapping("/routes/{id}/trips")
    @ResponseStatus(HttpStatus.CREATED)
    public Trip startTrip(@PathVariable UUID id, @RequestParam String direction) {
        return service.startTrip(id, direction);
    }

    @PostMapping("/trips/{id}/complete")
    public Trip completeTrip(@PathVariable UUID id) {
        return service.completeTrip(id);
    }

    /** Demo GPS simulator: positions are stored and shown as simulated. */
    @PostMapping("/trips/{id}/positions/simulated")
    public Position simulated(@PathVariable UUID id, @Valid @RequestBody PositionInput body) {
        return service.recordPosition(id, body, true);
    }
}
