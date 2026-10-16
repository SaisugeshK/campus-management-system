package com.college.approvals;

import com.college.approvals.ApprovalDtos.*;
import com.college.shared.security.CurrentUser;
import com.college.shared.web.PageResponse;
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
public class ApprovalController {

    private final ApprovalService approvals;
    private final WorkflowTemplateService templates;
    private final DelegationService delegations;
    private final CurrentUser currentUser;

    public ApprovalController(ApprovalService approvals, WorkflowTemplateService templates,
                              DelegationService delegations, CurrentUser currentUser) {
        this.approvals = approvals;
        this.templates = templates;
        this.delegations = delegations;
        this.currentUser = currentUser;
    }

    @GetMapping("/requests")
    public PageResponse<RequestSummary> mine(@RequestParam(required = false) String type,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer size) {
        return approvals.mine(type, status, page, size);
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public RequestDetail create(@Valid @RequestBody NewRequest body) {
        return approvals.detail(approvals.create(body).getId());
    }

    @GetMapping("/requests/types")
    public List<String> types() {
        currentUser.get();
        return templates.requestTypes();
    }

    @GetMapping("/requests/{id}")
    public RequestDetail get(@PathVariable UUID id) {
        return approvals.detail(id);
    }

    @PutMapping("/requests/{id}")
    public RequestDetail revise(@PathVariable UUID id, @Valid @RequestBody ReviseRequest body) {
        approvals.revise(id, body);
        return approvals.detail(id);
    }

    @PostMapping("/requests/{id}/submit")
    public RequestDetail submit(@PathVariable UUID id) {
        approvals.submit(id);
        return approvals.detail(id);
    }

    @PostMapping("/requests/{id}/decisions")
    public RequestDetail decide(@PathVariable UUID id, @Valid @RequestBody DecisionRequest body) {
        approvals.decide(id, body);
        return approvals.detail(id);
    }

    @PostMapping("/requests/{id}/cancel")
    public RequestDetail cancel(@PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
        approvals.cancel(id, body.reason());
        return approvals.detail(id);
    }

    @PostMapping("/requests/{id}/revoke")
    public RequestDetail revoke(@PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
        approvals.revoke(id, body.reason());
        return approvals.detail(id);
    }

    @PostMapping("/requests/{id}/comments")
    public RequestDetail comment(@PathVariable UUID id, @Valid @RequestBody CommentRequest body) {
        approvals.comment(id, body.comment());
        return approvals.detail(id);
    }

    @GetMapping("/approvals/inbox")
    public List<InboxItem> inbox() {
        return approvals.inbox();
    }

    @GetMapping("/approvals/templates")
    public List<TemplateView> templates(@RequestParam(defaultValue = "false") boolean includeInactive) {
        return templates.list(includeInactive);
    }

    @PostMapping("/approvals/templates")
    @ResponseStatus(HttpStatus.CREATED)
    public TemplateView createTemplate(@Valid @RequestBody TemplateInput body) {
        return templates.create(body);
    }

    @PutMapping("/approvals/templates/{id}")
    public TemplateView reviseTemplate(@PathVariable UUID id, @Valid @RequestBody TemplateInput body) {
        return templates.revise(id, body);
    }

    @PostMapping("/approvals/templates/{id}/deactivate")
    public TemplateView deactivateTemplate(@PathVariable UUID id) {
        return templates.deactivate(id);
    }

    @GetMapping("/delegations")
    public List<DelegationView> delegations() {
        return delegations.mine();
    }

    @PostMapping("/delegations")
    @ResponseStatus(HttpStatus.CREATED)
    public DelegationView createDelegation(@Valid @RequestBody DelegationInput body) {
        return delegations.create(body);
    }

    @PostMapping("/delegations/{id}/revoke")
    public DelegationView revokeDelegation(@PathVariable UUID id) {
        return delegations.revoke(id);
    }
}
