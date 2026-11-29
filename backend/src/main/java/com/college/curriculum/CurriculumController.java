package com.college.curriculum;

import com.college.curriculum.CurriculumDtos.*;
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
@RequestMapping("/api/v1")
public class CurriculumController {

    private final CurriculumService service;

    public CurriculumController(CurriculumService service) {
        this.service = service;
    }

    @GetMapping("/curricula")
    public List<VersionSummary> list(@RequestParam(required = false) UUID programId) {
        return service.list(programId);
    }

    @PostMapping("/curricula")
    @ResponseStatus(HttpStatus.CREATED)
    public VersionDetail create(@Valid @RequestBody NewVersionInput body) {
        return service.create(body);
    }

    @GetMapping("/curricula/{id}")
    public VersionDetail get(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PutMapping("/curricula/{id}")
    public VersionDetail update(@PathVariable UUID id, @Valid @RequestBody VersionUpdate body) {
        return service.update(id, body);
    }

    @PostMapping("/curricula/{id}/subjects")
    public VersionDetail addSubject(@PathVariable UUID id, @Valid @RequestBody SubjectInput body) {
        return service.saveSubject(id, null, body);
    }

    @PutMapping("/curricula/{id}/subjects/{csId}")
    public VersionDetail updateSubject(@PathVariable UUID id, @PathVariable UUID csId, @Valid @RequestBody SubjectInput body) {
        return service.saveSubject(id, csId, body);
    }

    @DeleteMapping("/curricula/{id}/subjects/{csId}")
    public VersionDetail removeSubject(@PathVariable UUID id, @PathVariable UUID csId) {
        return service.removeSubject(id, csId);
    }

    @PostMapping("/curricula/{id}/submit")
    public VersionDetail submit(@PathVariable UUID id) {
        return service.submit(id);
    }

    @PostMapping("/curricula/{id}/batches")
    public VersionDetail mapBatch(@PathVariable UUID id, @Valid @RequestBody MapBatchInput body) {
        return service.mapBatch(id, body);
    }

    @PostMapping("/curricula/{id}/retire")
    public VersionDetail retire(@PathVariable UUID id) {
        return service.retire(id);
    }

    @GetMapping("/lesson-plans")
    public LessonPlanProgress lessonPlan(@RequestParam UUID offeringId) {
        return service.lessonPlan(offeringId);
    }

    @PostMapping("/lesson-plans")
    @ResponseStatus(HttpStatus.CREATED)
    public LessonPlanView addLesson(@Valid @RequestBody LessonPlanInput body) {
        return service.saveLesson(null, body);
    }

    @PutMapping("/lesson-plans/{id}")
    public LessonPlanView updateLesson(@PathVariable UUID id, @Valid @RequestBody LessonPlanInput body) {
        return service.saveLesson(id, body);
    }

    @PostMapping("/lesson-plans/{id}/status")
    public LessonPlanView complete(@PathVariable UUID id, @Valid @RequestBody CompleteInput body) {
        return service.completeLesson(id, body);
    }

    @DeleteMapping("/lesson-plans/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteLesson(@PathVariable UUID id) {
        service.deleteLesson(id);
    }
}
