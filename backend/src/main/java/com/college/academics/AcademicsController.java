package com.college.academics;

import com.college.academics.AcademicsDtos.*;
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
@RequestMapping("/api/v1")
public class AcademicsController {

    private final AcademicsService service;

    public AcademicsController(AcademicsService service) {
        this.service = service;
    }

    @GetMapping("/subjects")
    public List<SubjectView> subjects(@RequestParam(required = false) UUID departmentId) {
        return service.subjects(departmentId);
    }

    @PostMapping("/subjects")
    @ResponseStatus(HttpStatus.CREATED)
    public SubjectView createSubject(@Valid @RequestBody SubjectRequest body) {
        return service.saveSubject(null, body);
    }

    @PutMapping("/subjects/{id}")
    public SubjectView updateSubject(@PathVariable UUID id, @Valid @RequestBody SubjectRequest body) {
        return service.saveSubject(id, body);
    }

    @GetMapping("/offerings")
    public List<OfferingView> offerings(@RequestParam(required = false) UUID termId, @RequestParam(required = false) UUID sectionId,
                                        @RequestParam(required = false) UUID staffId) {
        return service.offerings(termId, sectionId, staffId);
    }

    @PostMapping("/offerings")
    @ResponseStatus(HttpStatus.CREATED)
    public OfferingView createOffering(@Valid @RequestBody OfferingRequest body) {
        return service.saveOffering(null, body);
    }

    @PutMapping("/offerings/{id}")
    public OfferingView updateOffering(@PathVariable UUID id, @Valid @RequestBody OfferingRequest body) {
        return service.saveOffering(id, body);
    }
}
