package com.college.research;

import com.college.research.ResearchService.*;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/research")
public class ResearchController {

    private final ResearchService service;

    public ResearchController(ResearchService service) {
        this.service = service;
    }

    @GetMapping("/projects")
    public List<ProjectView> projects(@RequestParam(defaultValue = "false") boolean mine, @RequestParam(required = false) UUID departmentId) {
        return service.projects(mine, departmentId);
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectView create(@Valid @RequestBody ProjectInput body) {
        return service.create(body);
    }

    @GetMapping("/projects/{id}")
    public ProjectView project(@PathVariable UUID id) {
        return service.project(id);
    }

    @PutMapping("/projects/{id}")
    public ProjectView update(@PathVariable UUID id, @Valid @RequestBody ProjectInput body) {
        return service.update(id, body);
    }

    @PostMapping("/projects/{id}/status")
    public ProjectView status(@PathVariable UUID id, @Valid @RequestBody StatusInput body) {
        return service.setStatus(id, body);
    }

    @PostMapping("/projects/{id}/collaborators")
    public ProjectView addCollaborator(@PathVariable UUID id, @Valid @RequestBody CollaboratorInput body) {
        return service.addCollaborator(id, body);
    }

    @DeleteMapping("/projects/{id}/collaborators/{collaboratorId}")
    public ProjectView removeCollaborator(@PathVariable UUID id, @PathVariable UUID collaboratorId) {
        return service.removeCollaborator(id, collaboratorId);
    }

    @PostMapping("/projects/{id}/ethics")
    public ProjectView submitEthics(@PathVariable UUID id) {
        return service.submitEthics(id);
    }

    @GetMapping("/publications")
    public List<PublicationView> publications(@RequestParam(defaultValue = "false") boolean mine, @RequestParam(required = false) UUID departmentId,
                                              @RequestParam(required = false) Integer year) {
        return service.publications(mine, departmentId, year);
    }

    @PostMapping("/publications")
    @ResponseStatus(HttpStatus.CREATED)
    public PublicationView addPublication(@Valid @RequestBody PublicationInput body) {
        return service.addPublication(body);
    }

    @DeleteMapping("/publications/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePublication(@PathVariable UUID id) {
        service.deletePublication(id);
    }

    @GetMapping("/summary")
    public List<SummaryRow> summary(@RequestParam(required = false) Integer year) {
        return service.summary(year);
    }
}
