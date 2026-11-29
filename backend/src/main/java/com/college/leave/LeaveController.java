package com.college.leave;

import com.college.leave.LeaveDtos.*;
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
@RequestMapping("/api/v1")
public class LeaveController {

    private final LeaveService leave;
    private final CoverageService coverage;

    public LeaveController(LeaveService leave, CoverageService coverage) {
        this.leave = leave;
        this.coverage = coverage;
    }

    @GetMapping("/leave/types")
    public List<LeaveTypeView> types() {
        return leave.types();
    }

    @PostMapping("/leave/types")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveTypeView createType(@Valid @RequestBody LeaveTypeRequest body) {
        return leave.saveType(null, body);
    }

    @PutMapping("/leave/types/{id}")
    public LeaveTypeView updateType(@PathVariable UUID id, @Valid @RequestBody LeaveTypeRequest body) {
        return leave.saveType(id, body);
    }

    @GetMapping("/leave/balances")
    public List<BalanceView> balances(@RequestParam(required = false) UUID userId) {
        return leave.balances(userId);
    }

    @GetMapping("/leave/mine")
    public List<LeaveSummary> mine() {
        return leave.mine();
    }

    @GetMapping("/leave")
    public List<LeaveSummary> search(@RequestParam(required = false) String status,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return leave.search(status, from, to);
    }

    @PostMapping("/leave")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveDetail request(@Valid @RequestBody LeaveRequestInput body) {
        return leave.request(body);
    }

    @GetMapping("/leave/{id}")
    public LeaveDetail get(@PathVariable UUID id) {
        return leave.detail(id);
    }

    @PutMapping("/leave/{id}")
    public LeaveDetail revise(@PathVariable UUID id, @Valid @RequestBody LeaveRequestInput body) {
        return leave.revise(id, body);
    }

    @PostMapping("/leave/{id}/cancel")
    public LeaveDetail cancel(@PathVariable UUID id, @Valid @RequestBody ReasonInput body) {
        return leave.cancel(id, body.reason());
    }

    @PutMapping("/leave/{id}/handover")
    public LeaveDetail handover(@PathVariable UUID id, @Valid @RequestBody HandoverInput body) {
        return leave.updateHandover(id, body.handoverNotes());
    }

    @GetMapping("/coverage")
    public List<CoverageView> open(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return coverage.openCoverage(from, to);
    }

    @GetMapping("/coverage/mine")
    public List<CoverageView> mySubstitutions() {
        return coverage.mySubstitutions();
    }

    @GetMapping("/coverage/{id}/candidates")
    public List<Candidate> candidates(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean includeOtherDepartments) {
        return coverage.recommendations(id, includeOtherDepartments);
    }

    @GetMapping("/coverage/{id}/history")
    public List<CoverageEventView> history(@PathVariable UUID id) {
        return coverage.history(id);
    }

    @PostMapping("/coverage/{id}/offer")
    public CoverageView offer(@PathVariable UUID id, @Valid @RequestBody OfferRequest body) {
        return coverage.offer(id, body);
    }

    @PostMapping("/coverage/{id}/acknowledge")
    public CoverageView acknowledge(@PathVariable UUID id, @RequestBody(required = false) HandoverInput body) {
        return coverage.respond(id, true, body == null ? null : body.handoverNotes());
    }

    @PostMapping("/coverage/{id}/decline")
    public CoverageView decline(@PathVariable UUID id, @Valid @RequestBody ReasonInput body) {
        return coverage.respond(id, false, body.reason());
    }
}
