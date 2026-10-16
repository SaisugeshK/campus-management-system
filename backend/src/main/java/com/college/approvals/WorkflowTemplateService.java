package com.college.approvals;

import com.college.approvals.ApprovalDtos.StageInput;
import com.college.approvals.ApprovalDtos.TemplateInput;
import com.college.approvals.ApprovalDtos.TemplateView;
import com.college.approvals.domain.WorkflowTemplate;
import com.college.approvals.domain.WorkflowTemplateRepository;
import com.college.approvals.domain.WorkflowTemplateStage;
import com.college.identity.domain.RoleRepository;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Approval template administration. Editing never mutates a template in use: it deactivates the old version and
 * creates a new one. Submitted requests keep their own snapshot.
 */
@Service
@Transactional
public class WorkflowTemplateService {

    private final WorkflowTemplateRepository templates;
    private final RoleRepository roles;
    private final CurrentUser currentUser;
    private final AuditService audit;

    public WorkflowTemplateService(WorkflowTemplateRepository templates, RoleRepository roles, CurrentUser currentUser,
                                   AuditService audit) {
        this.templates = templates;
        this.roles = roles;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<TemplateView> list(boolean includeInactive) {
        currentUser.get();
        return templates.findAllByOrderByRequestTypeAscTemplateVersionDesc().stream()
                .filter(t -> includeInactive || t.isActive()).map(WorkflowTemplateService::view).toList();
    }

    /** Request types that users may raise from the generic requests screen. */
    @Transactional(readOnly = true)
    public List<String> requestTypes() {
        return templates.findAllByOrderByRequestTypeAscTemplateVersionDesc().stream().filter(WorkflowTemplate::isActive)
                .map(WorkflowTemplate::getRequestType).distinct().toList();
    }

    public TemplateView create(TemplateInput in) {
        currentUser.require("approvals.templates");
        WorkflowTemplate t = new WorkflowTemplate();
        apply(t, in);
        t.setTemplateVersion(1);
        t = templates.save(t);
        audit.record("workflow_template.create", "WorkflowTemplate", t.getId(), t.getRequestType() + " " + t.getName());
        return view(t);
    }

    public TemplateView revise(UUID id, TemplateInput in) {
        currentUser.require("approvals.templates");
        WorkflowTemplate old = templates.findById(id).orElseThrow(() -> ApiException.notFound("Template"));
        if (!old.isActive()) throw ApiException.rule("inactive_template", "Only the active version can be revised");
        old.setActive(false);
        templates.save(old);
        WorkflowTemplate t = new WorkflowTemplate();
        apply(t, in);
        t.setTemplateVersion(old.getTemplateVersion() + 1);
        t = templates.save(t);
        audit.record("workflow_template.revise", "WorkflowTemplate", t.getId(),
                t.getRequestType() + " v" + t.getTemplateVersion() + " replaces v" + old.getTemplateVersion());
        return view(t);
    }

    public TemplateView deactivate(UUID id) {
        currentUser.require("approvals.templates");
        WorkflowTemplate t = templates.findById(id).orElseThrow(() -> ApiException.notFound("Template"));
        t.setActive(false);
        audit.record("workflow_template.deactivate", "WorkflowTemplate", id, t.getRequestType());
        return view(templates.save(t));
    }

    private void apply(WorkflowTemplate t, TemplateInput in) {
        if (in.minAmount() != null && in.maxAmount() != null && in.maxAmount().compareTo(in.minAmount()) < 0) {
            throw ApiException.badRequest("invalid_range", "Maximum amount is below minimum amount");
        }
        t.setRequestType(in.requestType());
        t.setName(in.name().trim());
        t.setDepartmentId(in.departmentId());
        t.setMinAmount(in.minAmount());
        t.setMaxAmount(in.maxAmount());
        t.setRequiredAttachments(in.requiredAttachments() == null ? 0 : in.requiredAttachments());
        t.setDescription(in.description());
        t.getStages().clear();
        for (StageInput si : in.stages()) {
            roles.findByCode(si.approverRole()).orElseThrow(() -> ApiException.badRequest("unknown_role", "Unknown role " + si.approverRole()));
            if (si.escalateToRole() != null && !si.escalateToRole().isBlank()) {
                roles.findByCode(si.escalateToRole()).orElseThrow(() -> ApiException.badRequest("unknown_role", "Unknown role " + si.escalateToRole()));
            }
            if ("NAMED_USER".equals(si.approverScope()) && si.namedUserId() == null) {
                throw ApiException.badRequest("named_user_required", "Named-user stages need a user");
            }
            WorkflowTemplateStage s = new WorkflowTemplateStage();
            s.setSeq(si.seq());
            s.setName(si.name().trim());
            s.setApproverRole(si.approverRole());
            s.setApproverScope(si.approverScope());
            s.setNamedUserId(si.namedUserId());
            s.setQuorum(si.quorum() == null ? 1 : si.quorum());
            s.setDueHours(si.dueHours() == null ? 48 : si.dueHours());
            s.setEscalateToRole(si.escalateToRole() == null || si.escalateToRole().isBlank() ? null : si.escalateToRole());
            s.setMinAmount(si.minAmount());
            t.getStages().add(s);
        }
    }

    static TemplateView view(WorkflowTemplate t) {
        return new TemplateView(t.getId(), t.getRequestType(), t.getName(), t.getDepartmentId(), t.getMinAmount(),
                t.getMaxAmount(), t.getTemplateVersion(), t.isActive(), t.getRequiredAttachments(), t.getDescription(),
                t.getStages().stream().map(s -> new StageInput(s.getSeq(), s.getName(), s.getApproverRole(), s.getApproverScope(),
                        s.getNamedUserId(), s.getQuorum(), s.getDueHours(), s.getEscalateToRole(), s.getMinAmount())).toList());
    }
}
