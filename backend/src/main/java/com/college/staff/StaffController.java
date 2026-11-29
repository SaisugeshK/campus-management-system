package com.college.staff;

import com.college.shared.web.PageResponse;
import com.college.staff.StaffDtos.*;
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
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff")
public class StaffController {

    private final StaffService service;
    private final RecruitmentService recruitment;

    public StaffController(StaffService service, RecruitmentService recruitment) {
        this.service = service;
        this.recruitment = recruitment;
    }

    @GetMapping
    public PageResponse<StaffSummary> search(@RequestParam(required = false) String q, @RequestParam(required = false) UUID departmentId,
                                             @RequestParam(required = false) String staffType, @RequestParam(required = false) String status,
                                             @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.search(q, departmentId, staffType, status, page, size);
    }

    @GetMapping("/me")
    public StaffDetail me() {
        return service.detail(service.mine().getId());
    }

    @GetMapping("/clearance-tasks")
    public List<Map<String, Object>> clearanceTasks() {
        return service.myClearanceTasks();
    }

    @GetMapping("/{id}")
    public StaffDetail get(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StaffDetail create(@Valid @RequestBody StaffRequest body) {
        return service.create(body);
    }

    @PutMapping("/{id}")
    public StaffDetail update(@PathVariable UUID id, @Valid @RequestBody StaffRequest body) {
        return service.update(id, body);
    }

    @PostMapping("/{id}/transfer")
    public StaffDetail transfer(@PathVariable UUID id, @Valid @RequestBody TransferRequest body) {
        return service.transfer(id, body);
    }

    @PostMapping("/{id}/qualifications")
    public StaffDetail addQualification(@PathVariable UUID id, @Valid @RequestBody QualificationRequest body) {
        return service.addQualification(id, body);
    }

    @DeleteMapping("/{id}/qualifications/{qid}")
    public StaffDetail removeQualification(@PathVariable UUID id, @PathVariable UUID qid) {
        return service.removeQualification(id, qid);
    }

    @PostMapping("/{id}/activate")
    public StaffDetail activate(@PathVariable UUID id) {
        return service.activate(id);
    }

    @PostMapping("/{id}/exit")
    public StaffDetail startExit(@PathVariable UUID id, @Valid @RequestBody ExitRequest body) {
        return service.startExit(id, body);
    }

    @PostMapping("/{id}/exit/complete")
    public StaffDetail completeExit(@PathVariable UUID id) {
        return service.completeExit(id);
    }

    @PutMapping("/{id}/clearance/{itemId}")
    public StaffDetail updateClearance(@PathVariable UUID id, @PathVariable UUID itemId, @Valid @RequestBody ClearanceUpdate body) {
        return service.updateClearance(id, itemId, body);
    }

    @GetMapping("/recruitment/openings")
    public List<OpeningView> openings() {
        return recruitment.list();
    }

    @PostMapping("/recruitment/openings")
    @ResponseStatus(HttpStatus.CREATED)
    public OpeningView createOpening(@Valid @RequestBody OpeningRequest body) {
        return recruitment.save(null, body);
    }

    @PutMapping("/recruitment/openings/{id}")
    public OpeningView updateOpening(@PathVariable UUID id, @Valid @RequestBody OpeningRequest body) {
        return recruitment.save(id, body);
    }

    @GetMapping("/recruitment/openings/{id}/candidates")
    public List<CandidateView> candidates(@PathVariable UUID id) {
        return recruitment.candidates(id);
    }

    @PostMapping("/recruitment/openings/{id}/candidates")
    @ResponseStatus(HttpStatus.CREATED)
    public CandidateView addCandidate(@PathVariable UUID id, @Valid @RequestBody CandidateRequest body) {
        return recruitment.addCandidate(id, body);
    }

    @PostMapping("/recruitment/candidates/{id}/stage")
    public CandidateView moveCandidate(@PathVariable UUID id, @Valid @RequestBody CandidateStageRequest body) {
        return recruitment.move(id, body);
    }
}
