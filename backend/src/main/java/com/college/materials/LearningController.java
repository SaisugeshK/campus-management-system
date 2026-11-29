package com.college.materials;

import com.college.materials.LearningDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class LearningController {

    private final LearningService service;

    public LearningController(LearningService service) {
        this.service = service;
    }

    @GetMapping("/courses")
    public List<CourseCard> courses() {
        return service.courses();
    }

    @GetMapping("/courses/{offeringId}")
    public CourseDetail course(@PathVariable UUID offeringId) {
        return service.course(offeringId);
    }

    @PostMapping("/materials")
    @ResponseStatus(HttpStatus.CREATED)
    public MaterialView createMaterial(@Valid @RequestBody MaterialInput body) {
        return service.saveMaterial(null, body);
    }

    @PutMapping("/materials/{id}")
    public MaterialView updateMaterial(@PathVariable UUID id, @Valid @RequestBody MaterialInput body) {
        return service.saveMaterial(id, body);
    }

    @DeleteMapping("/materials/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMaterial(@PathVariable UUID id) {
        service.deleteMaterial(id);
    }

    @PostMapping("/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentView createAssignment(@Valid @RequestBody AssignmentInput body) {
        return service.saveAssignment(null, body);
    }

    @PutMapping("/assignments/{id}")
    public AssignmentView updateAssignment(@PathVariable UUID id, @Valid @RequestBody AssignmentInput body) {
        return service.saveAssignment(id, body);
    }

    @PostMapping("/assignments/{id}/publish")
    public AssignmentView publish(@PathVariable UUID id) {
        return service.setAssignmentStatus(id, "PUBLISHED");
    }

    @PostMapping("/assignments/{id}/close")
    public AssignmentView close(@PathVariable UUID id) {
        return service.setAssignmentStatus(id, "CLOSED");
    }

    @GetMapping("/assignments/{id}")
    public AssignmentDetail assignment(@PathVariable UUID id) {
        return service.assignment(id);
    }

    @PostMapping("/assignments/{id}/submission")
    public SubmissionView submit(@PathVariable UUID id, @Valid @RequestBody SubmissionInput body) {
        return service.submit(id, body);
    }

    @PostMapping("/submissions/{id}/grade")
    public SubmissionView grade(@PathVariable UUID id, @Valid @RequestBody GradeInput body) {
        return service.grade(id, body);
    }
}
