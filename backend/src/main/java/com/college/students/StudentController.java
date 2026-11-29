package com.college.students;

import com.college.shared.web.PageResponse;
import com.college.students.StudentDtos.*;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/students")
public class StudentController {

    private final StudentService service;

    public StudentController(StudentService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<StudentSummary> search(@RequestParam(required = false) String q, @RequestParam(required = false) UUID programId,
                                               @RequestParam(required = false) UUID batchId, @RequestParam(required = false) UUID sectionId,
                                               @RequestParam(required = false) String status, @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size) {
        return service.search(q, programId, batchId, sectionId, status, page, size);
    }

    @GetMapping("/me")
    public StudentDetail me() {
        return service.detail(service.mine().getId());
    }

    @GetMapping("/my-children")
    public List<StudentSummary> myChildren() {
        return service.myChildren();
    }

    @GetMapping("/{id}")
    public StudentDetail get(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PutMapping("/{id}")
    public StudentDetail update(@PathVariable UUID id, @Valid @RequestBody StudentUpdate body) {
        return service.update(id, body);
    }

    @PostMapping("/{id}/section")
    public StudentDetail changeSection(@PathVariable UUID id, @Valid @RequestBody SectionChange body) {
        return service.changeSection(id, body);
    }

    @PostMapping("/{id}/status")
    public StudentDetail changeStatus(@PathVariable UUID id, @Valid @RequestBody StatusChange body) {
        return service.changeStatus(id, body);
    }

    @PostMapping("/{id}/guardians")
    public StudentDetail addGuardian(@PathVariable UUID id, @Valid @RequestBody GuardianRequest body) {
        return service.addGuardian(id, body);
    }

    @PutMapping("/{id}/guardians/{linkId}")
    public StudentDetail updateGuardian(@PathVariable UUID id, @PathVariable UUID linkId, @Valid @RequestBody GuardianLinkUpdate body) {
        return service.updateGuardianLink(id, linkId, body);
    }

    @GetMapping("/promotions/preview")
    public PromotionPreview preview(@RequestParam UUID batchId) {
        return service.previewPromotion(batchId);
    }

    @PostMapping("/promotions")
    public PromotionPreview promote(@Valid @RequestBody PromotionRequest body) {
        return service.promote(body);
    }
}
