package com.college.quality;

import com.college.quality.AccreditationService.Evidence;
import com.college.quality.AccreditationService.EvidenceInput;
import com.college.quality.SurveyService.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
public class QualityController {

    public record StatusBody(@NotBlank String status) {
    }

    private final SurveyService surveys;
    private final AccreditationService accreditation;

    public QualityController(SurveyService surveys, AccreditationService accreditation) {
        this.surveys = surveys;
        this.accreditation = accreditation;
    }

    @GetMapping("/surveys")
    public List<SurveyView> surveys() {
        return surveys.list();
    }

    @PostMapping("/surveys")
    @ResponseStatus(HttpStatus.CREATED)
    public SurveyView create(@Valid @RequestBody SurveyInput body) {
        return surveys.save(null, body);
    }

    @GetMapping("/surveys/{id}")
    public SurveyView survey(@PathVariable UUID id) {
        return surveys.detail(id);
    }

    @PutMapping("/surveys/{id}")
    public SurveyView update(@PathVariable UUID id, @Valid @RequestBody SurveyInput body) {
        return surveys.save(id, body);
    }

    @PostMapping("/surveys/{id}/status")
    public SurveyView status(@PathVariable UUID id, @Valid @RequestBody StatusBody body) {
        return surveys.setStatus(id, body.status());
    }

    @PostMapping("/surveys/{id}/responses")
    @ResponseStatus(HttpStatus.CREATED)
    public SurveyView submit(@PathVariable UUID id, @Valid @RequestBody SubmitInput body) {
        return surveys.submit(id, body);
    }

    @GetMapping("/surveys/{id}/results")
    public Results results(@PathVariable UUID id) {
        return surveys.results(id);
    }

    @GetMapping("/accreditation")
    public List<Evidence> evidence(@RequestParam(required = false) String framework, @RequestParam(required = false) String criterion) {
        return accreditation.list(framework, criterion);
    }

    @PostMapping("/accreditation")
    @ResponseStatus(HttpStatus.CREATED)
    public Evidence createEvidence(@Valid @RequestBody EvidenceInput body) {
        return accreditation.save(null, body);
    }

    @PutMapping("/accreditation/{id}")
    public Evidence updateEvidence(@PathVariable UUID id, @Valid @RequestBody EvidenceInput body) {
        return accreditation.save(id, body);
    }
}
