package com.college.placements;

import com.college.placements.PlacementService.*;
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
@RequestMapping("/api/v1/placements")
public class PlacementController {

    private final PlacementService service;

    public PlacementController(PlacementService service) {
        this.service = service;
    }

    @GetMapping("/companies")
    public List<Company> companies() {
        return service.companies();
    }

    @PostMapping("/companies")
    @ResponseStatus(HttpStatus.CREATED)
    public Company createCompany(@Valid @RequestBody CompanyInput body) {
        return service.saveCompany(null, body);
    }

    @PutMapping("/companies/{id}")
    public Company updateCompany(@PathVariable UUID id, @Valid @RequestBody CompanyInput body) {
        return service.saveCompany(id, body);
    }

    @GetMapping("/drives")
    public List<Drive> drives(@RequestParam(required = false) String status) {
        return service.drives(status);
    }

    @PostMapping("/drives")
    @ResponseStatus(HttpStatus.CREATED)
    public Drive createDrive(@Valid @RequestBody DriveInput body) {
        return service.saveDrive(null, body);
    }

    @GetMapping("/drives/{id}")
    public Drive drive(@PathVariable UUID id) {
        return service.driveDetail(id);
    }

    @PutMapping("/drives/{id}")
    public Drive updateDrive(@PathVariable UUID id, @Valid @RequestBody DriveInput body) {
        return service.saveDrive(id, body);
    }

    @PostMapping("/drives/{id}/status")
    public Drive status(@PathVariable UUID id, @Valid @RequestBody DriveStatusInput body) {
        return service.setDriveStatus(id, body);
    }

    @PostMapping("/drives/{id}/apply")
    @ResponseStatus(HttpStatus.CREATED)
    public Application apply(@PathVariable UUID id) {
        return service.apply(id);
    }

    @GetMapping("/drives/{id}/applications")
    public List<Application> applications(@PathVariable UUID id) {
        return service.driveApplications(id);
    }

    @GetMapping("/applications/mine")
    public List<Application> mine() {
        return service.myApplications();
    }

    @PostMapping("/applications/{id}/withdraw")
    public Application withdraw(@PathVariable UUID id) {
        return service.withdraw(id);
    }

    @PostMapping("/applications/{id}/status")
    public Application updateApplication(@PathVariable UUID id, @Valid @RequestBody ApplicationStatusInput body) {
        return service.updateApplication(id, body);
    }

    @PostMapping("/applications/{id}/offer")
    public Application offer(@PathVariable UUID id, @Valid @RequestBody OfferInput body) {
        return service.makeOffer(id, body);
    }

    @PostMapping("/offers/{id}/respond")
    public Application respond(@PathVariable UUID id, @Valid @RequestBody RespondInput body) {
        return service.respond(id, body);
    }

    @GetMapping("/stats")
    public Stats stats(@RequestParam(required = false) Integer graduatingYear) {
        return service.stats(graduatingYear);
    }
}
