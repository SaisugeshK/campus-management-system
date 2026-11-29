package com.college.admissions;

import com.college.admissions.AdmissionDtos.*;
import com.college.shared.web.PageResponse;
import jakarta.servlet.http.HttpServletRequest;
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
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class AdmissionController {

    private final AdmissionService service;

    public AdmissionController(AdmissionService service) {
        this.service = service;
    }

    @GetMapping("/admissions")
    public PageResponse<ApplicationSummary> search(@RequestParam(required = false) String status, @RequestParam(required = false) UUID programId,
                                                   @RequestParam(required = false) String q, @RequestParam(required = false) Integer page,
                                                   @RequestParam(required = false) Integer size) {
        return service.search(status, programId, q, page, size);
    }

    @PostMapping("/admissions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApplicationDetail create(@Valid @RequestBody ApplicationRequest body, @RequestParam(defaultValue = "false") boolean submit) {
        return service.create(body, submit);
    }

    @GetMapping("/admissions/{id}")
    public ApplicationDetail get(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PutMapping("/admissions/{id}")
    public ApplicationDetail update(@PathVariable UUID id, @Valid @RequestBody ApplicationRequest body) {
        return service.update(id, body);
    }

    @PostMapping("/admissions/{id}/submit")
    public ApplicationDetail submit(@PathVariable UUID id) {
        return service.transition(id, "SUBMIT", null);
    }

    @PostMapping("/admissions/{id}/review")
    public ApplicationDetail startReview(@PathVariable UUID id) {
        return service.transition(id, "START_REVIEW", null);
    }

    @PostMapping("/admissions/{id}/return")
    public ApplicationDetail returnForCorrection(@PathVariable UUID id, @Valid @RequestBody NoteRequest body) {
        return service.transition(id, "RETURN", body.note());
    }

    @PostMapping("/admissions/{id}/withdraw")
    public ApplicationDetail withdraw(@PathVariable UUID id, @Valid @RequestBody NoteRequest body) {
        return service.transition(id, "WITHDRAW", body.note());
    }

    @PostMapping("/admissions/{id}/documents")
    public ApplicationDetail documents(@PathVariable UUID id, @Valid @RequestBody DocumentReview body) {
        return service.reviewDocuments(id, body);
    }

    @PostMapping("/admissions/{id}/decision")
    public ApplicationDetail decide(@PathVariable UUID id, @Valid @RequestBody DecisionRequest body) {
        return service.decide(id, body);
    }

    @PostMapping("/admissions/{id}/offer-acceptance")
    public ApplicationDetail recordOfferAcceptance(@PathVariable UUID id, @Valid @RequestBody NoteRequest body) {
        return service.transition(id, "RECORD_OFFER_ACCEPTANCE", body.note());
    }

    @PostMapping("/admissions/{id}/enroll")
    public EnrollResult enroll(@PathVariable UUID id) {
        return service.enroll(id);
    }

    // ---- public applicant endpoints (no sign-in; rate limited)

    @GetMapping("/public/admissions/programs")
    public List<Map<String, Object>> programs() {
        return service.publicPrograms();
    }

    @PostMapping("/public/admissions")
    @ResponseStatus(HttpStatus.CREATED)
    public PublicStatus apply(@Valid @RequestBody ApplicationRequest body, HttpServletRequest request) {
        return service.publicApply(body, request.getRemoteAddr());
    }

    @PostMapping("/public/admissions/status")
    public PublicStatus status(@Valid @RequestBody PublicStatusRequest body, HttpServletRequest request) {
        return service.publicStatus(body, request.getRemoteAddr());
    }

    @GetMapping("/public/admissions/offer")
    public OfferView offer(@RequestParam String token) {
        return service.offer(token);
    }

    @PostMapping("/public/admissions/offer/accept")
    public OfferView acceptOffer(@Valid @RequestBody TokenRequest body) {
        return service.acceptOffer(body.token());
    }
}
