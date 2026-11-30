package com.college.approvals;

import com.college.approvals.ApprovalDtos.*;
import com.college.approvals.domain.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.web.PageResponse;
import com.college.shared.web.Paging;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Configurable multi-stage approval engine (PLAN.md 6.2).
 *
 * <ul>
 *   <li>Template chosen by type, department and amount, snapshotted at first submission.</li>
 *   <li>Stages with equal seq run in parallel; each needs its quorum of approvals.</li>
 *   <li>Decisions lock the request row; one decision per actor per stage; no self-approval, even via delegation.</li>
 *   <li>Completion applies the domain effect exactly once in the same transaction.</li>
 *   <li>Escalation alerts, it never approves.</li>
 * </ul>
 */
@Service
@Transactional
public class ApprovalService {

    public static final String ENTITY = "ApprovalRequest";
    private static final int MAX_REROUTES = 3;

    private final ApprovalRequestRepository requests;
    private final RequestStageRepository stages;
    private final RequestDecisionRepository decisions;
    private final RequestVersionRepository versions;
    private final WorkflowTemplateRepository templates;
    private final DelegationRepository delegations;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JsonMapper json;
    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final Map<String, ApprovalEffectHandler> handlers;
    private final Map<String, StageApproverResolver> resolvers;

    public ApprovalService(ApprovalRequestRepository requests, RequestStageRepository stages,
                           RequestDecisionRepository decisions, RequestVersionRepository versions,
                           WorkflowTemplateRepository templates, DelegationRepository delegations,
                           CurrentUser currentUser, AuditService audit, NotificationService notifications,
                           JsonMapper json, JdbcTemplate jdbc, AppProperties props,
                           List<ApprovalEffectHandler> handlers, List<StageApproverResolver> resolvers) {
        this.requests = requests;
        this.stages = stages;
        this.decisions = decisions;
        this.versions = versions;
        this.templates = templates;
        this.delegations = delegations;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.json = json;
        this.jdbc = jdbc;
        this.props = props;
        this.handlers = handlers.stream().collect(Collectors.toMap(ApprovalEffectHandler::requestType, Function.identity()));
        this.resolvers = resolvers.stream().collect(Collectors.toMap(StageApproverResolver::scope, Function.identity()));
    }

    // =================================================================== creation and submission

    /** Creates a draft owned by the current user (generic permission requests from the requests screen). */
    public ApprovalRequest create(NewRequest req) {
        AuthContext ctx = currentUser.require("requests.create");
        if (handlers.containsKey(req.requestType()) && handlers.get(req.requestType()).ownsCreation()) {
            // Domain-owned types (leave, bookings...) must be created through their module so the subject exists.
            throw ApiException.badRequest("domain_request_type", "Create " + req.requestType() + " requests from its own screen");
        }
        if (templates.findByRequestTypeAndActiveTrue(req.requestType()).isEmpty()) {
            throw ApiException.badRequest("unknown_request_type", "No approval workflow is configured for " + req.requestType());
        }
        ApprovalRequest r = createInternal(ctx.userId(), req.requestType(), req.title(), req.departmentId(),
                req.amount(), req.payload(), null, null);
        if (Boolean.TRUE.equals(req.submit())) submit(r.getId());
        return r;
    }

    /** Used by domain modules: creates a draft for the current user linked to a domain subject. */
    public ApprovalRequest createForSubject(String type, String title, UUID departmentId, BigDecimal amount,
                                            Object payload, String subjectType, UUID subjectId) {
        UUID requester = currentUser.id();
        return createInternal(requester, type, title, departmentId, amount,
                payload == null ? null : (payload instanceof String s ? s : json.writeValueAsString(payload)),
                subjectType, subjectId);
    }

    private ApprovalRequest createInternal(UUID requester, String type, String title, UUID departmentId,
                                           BigDecimal amount, String payload, String subjectType, UUID subjectId) {
        if (payload != null && !payload.isBlank()) {
            try {
                json.readTree(payload);
            } catch (Exception e) {
                throw ApiException.badRequest("invalid_payload", "Request details must be valid JSON");
            }
        }
        ApprovalRequest r = new ApprovalRequest();
        r.setRequestType(type);
        r.setTitle(title.trim());
        r.setRequesterId(requester);
        r.setDepartmentId(departmentId);
        r.setAmount(amount);
        r.setCurrency(amount == null ? null : props.currency());
        r.setPayload(payload);
        r.setSubjectType(subjectType);
        r.setSubjectId(subjectId);
        r = requests.save(r);
        saveVersion(r, requester, "Created");
        audit.record("request.create", ENTITY, r.getId(), type + ": " + r.getTitle());
        return r;
    }

    /** Submits a draft, or resubmits a returned request as a new round with the original template snapshot. */
    public ApprovalRequest submit(UUID id) {
        ApprovalRequest r = lock(id);
        UUID me = currentUser.id();
        if (!r.getRequesterId().equals(me)) throw ApiException.forbidden("Only the requester can submit");
        if (r.getStatus() != ApprovalRequest.Status.DRAFT && r.getStatus() != ApprovalRequest.Status.RETURNED) {
            throw ApiException.rule("invalid_state", "Only draft or returned requests can be submitted");
        }
        boolean resubmission = r.getStatus() == ApprovalRequest.Status.RETURNED;
        TemplateSnapshot snapshot;
        if (r.getTemplateSnapshot() == null) {
            WorkflowTemplate t = selectTemplate(r);
            snapshot = snapshotOf(t);
            r.setTemplateId(t.getId());
            r.setTemplateSnapshot(json.writeValueAsString(snapshot));
        } else {
            snapshot = snapshot(r);
        }
        int attachments = countAttachments(r.getId());
        if (attachments < snapshot.requiredAttachments()) {
            throw ApiException.rule("attachments_required",
                    "This request needs at least " + snapshot.requiredAttachments() + " attachment(s)");
        }
        r.setRound(r.getRound() + 1);
        r.setStatus(ApprovalRequest.Status.PENDING);
        r.setSubmittedAt(Instant.now());
        r.setCompletedAt(null);
        List<RequestStage> created = new ArrayList<>();
        for (TemplateSnapshot.StageSpec spec : snapshot.stages()) {
            if (spec.minAmount() != null && (r.getAmount() == null || r.getAmount().compareTo(spec.minAmount()) < 0)) {
                continue; // threshold stage not applicable to this amount
            }
            RequestStage s = new RequestStage();
            s.setRequestId(r.getId());
            s.setRound(r.getRound());
            s.setSeq(spec.seq());
            s.setName(spec.name());
            s.setApproverRole(spec.approverRole());
            s.setApproverScope(spec.approverScope());
            s.setNamedUserId(spec.namedUserId());
            s.setQuorum(spec.quorum());
            s.setEscalateToRole(spec.escalateToRole());
            s.setStatus(RequestStage.WAITING);
            created.add(s);
        }
        if (created.isEmpty()) throw ApiException.rule("no_stages", "The workflow has no applicable approval stages");
        stages.saveAll(created);
        record(r, null, resubmission ? "RESUBMIT" : "SUBMIT", null, me, null);
        audit.record(resubmission ? "request.resubmit" : "request.submit", ENTITY, r.getId(), r.getTitle());
        ApprovalEffectHandler h = handlers.get(r.getRequestType());
        if (h != null) h.onSubmitted(r);
        activateNext(r, snapshot, 0);
        return requests.save(r);
    }

    private WorkflowTemplate selectTemplate(ApprovalRequest r) {
        return templates.findByRequestTypeAndActiveTrue(r.getRequestType()).stream()
                .filter(t -> t.getDepartmentId() == null || t.getDepartmentId().equals(r.getDepartmentId()))
                .filter(t -> t.getMinAmount() == null || (r.getAmount() != null && r.getAmount().compareTo(t.getMinAmount()) >= 0))
                .filter(t -> t.getMaxAmount() == null || r.getAmount() == null || r.getAmount().compareTo(t.getMaxAmount()) <= 0)
                .min(Comparator.comparing((WorkflowTemplate t) -> t.getDepartmentId() == null ? 1 : 0)
                        .thenComparing(WorkflowTemplate::getTemplateVersion, Comparator.reverseOrder()))
                .orElseThrow(() -> ApiException.rule("no_workflow", "No approval workflow matches this request"));
    }

    private static TemplateSnapshot snapshotOf(WorkflowTemplate t) {
        return new TemplateSnapshot(t.getId(), t.getName(), t.getTemplateVersion(), t.getRequiredAttachments(),
                t.getStages().stream().map(s -> new TemplateSnapshot.StageSpec(s.getSeq(), s.getName(), s.getApproverRole(),
                        s.getApproverScope(), s.getNamedUserId(), s.getQuorum(), s.getDueHours(), s.getEscalateToRole(),
                        s.getMinAmount())).toList());
    }

    private TemplateSnapshot snapshot(ApprovalRequest r) {
        return r.getTemplateSnapshot() == null ? null : json.readValue(r.getTemplateSnapshot(), TemplateSnapshot.class);
    }

    /**
     * Activates the next sequence group after {@code afterSeq}. DEPARTMENT stages on requests without a department
     * are skipped; stages nobody but the requester could decide are re-routed upward (never auto-approved).
     * Completes the request when no stages remain.
     */
    private void activateNext(ApprovalRequest r, TemplateSnapshot snapshot, int afterSeq) {
        List<RequestStage> roundStages = stages.findByRequestIdAndRound(r.getId(), r.getRound());
        OptionalInt next = roundStages.stream().filter(s -> s.getSeq() > afterSeq && RequestStage.WAITING.equals(s.getStatus()))
                .mapToInt(RequestStage::getSeq).min();
        if (next.isEmpty()) {
            complete(r, ApprovalRequest.Status.APPROVED);
            return;
        }
        int seq = next.getAsInt();
        r.setCurrentSeq(seq);
        boolean anyActive = false;
        Instant now = Instant.now();
        for (RequestStage s : roundStages) {
            if (s.getSeq() != seq) continue;
            if ("DEPARTMENT".equals(s.getApproverScope()) && r.getDepartmentId() == null) {
                s.setStatus(RequestStage.SKIPPED);
                s.setCompletedAt(now);
                stages.save(s);
                continue;
            }
            rerouteIfNoIndependentApprover(r, s);
            int dueHours = snapshot.stages().stream().filter(sp -> sp.seq() == s.getSeq() && sp.name().equals(s.getName()))
                    .map(TemplateSnapshot.StageSpec::dueHours).findFirst().orElse(48);
            s.setStatus(RequestStage.PENDING);
            s.setActivatedAt(now);
            s.setDueAt(now.plus(Duration.ofHours(dueHours)));
            stages.save(s);
            anyActive = true;
            List<UUID> approvers = candidates(r, s);
            notifications.notifyAll(approvers, "approval", "Approval needed: " + r.getTitle(),
                    s.getName() + " for a " + label(r.getRequestType()) + " request", "/approvals/" + r.getId());
        }
        if (!anyActive) activateNext(r, snapshot, seq);
    }

    private void rerouteIfNoIndependentApprover(ApprovalRequest r, RequestStage s) {
        for (int i = 0; i < MAX_REROUTES; i++) {
            List<UUID> candidates = candidates(r, s).stream().filter(u -> !u.equals(r.getRequesterId())).toList();
            if (!candidates.isEmpty()) return;
            String target = s.getEscalateToRole() != null && !s.getEscalateToRole().equals(s.getApproverRole())
                    ? s.getEscalateToRole()
                    : ("PRINCIPAL".equals(s.getApproverRole()) ? "SUPER_ADMIN" : "PRINCIPAL");
            String note = "Re-routed from " + s.getApproverRole() + " to " + target + ": no independent approver available";
            s.setApproverRole(target);
            // An HOD escalation stays within the request's department; other roles act college-wide.
            s.setApproverScope("HOD".equals(target) && r.getDepartmentId() != null ? "DEPARTMENT" : "COLLEGE");
            s.setNamedUserId(null);
            s.setEscalateToRole(null);
            s.setName(s.getName() + " (re-routed)");
            record(r, s.getId(), "COMMENT", note, null, null);
        }
    }

    /** Users who may decide a stage directly (not via delegation). */
    public List<UUID> candidates(ApprovalRequest r, RequestStage s) {
        return switch (s.getApproverScope()) {
            case "NAMED_USER" -> s.getNamedUserId() == null ? List.of() : List.of(s.getNamedUserId());
            case "COLLEGE" -> notifications.usersWithRole(s.getApproverRole(), null);
            case "DEPARTMENT" -> notifications.usersWithRole(s.getApproverRole(), r.getDepartmentId());
            default -> {
                StageApproverResolver resolver = resolvers.get(s.getApproverScope());
                yield resolver == null ? List.of() : resolver.approvers(r, s.getApproverRole());
            }
        };
    }

    // =================================================================== decisions

    public ApprovalRequest decide(UUID id, DecisionRequest d) {
        AuthContext ctx = currentUser.get();
        ApprovalRequest r = lock(id);
        if (d.version() != null && !d.version().equals(r.getVersion())) {
            throw ApiException.conflict("concurrent_modification", "The request changed since you opened it. Reload and try again.");
        }
        if (r.getStatus() != ApprovalRequest.Status.PENDING) {
            throw ApiException.rule("invalid_state", "This request is no longer awaiting decisions");
        }
        Authority authority = authorityFor(ctx, r, d.stageId())
                .orElseThrow(() -> ApiException.forbidden("You are not an approver for the current stage"));
        RequestStage stage = authority.stage();
        if (r.getRequesterId().equals(ctx.userId()) || r.getRequesterId().equals(authority.onBehalfOf())) {
            throw ApiException.forbidden("Requesters cannot approve their own requests");
        }
        if (decisions.existsByStageIdAndActorId(stage.getId(), ctx.userId())
                || (authority.onBehalfOf() != null && decisions.existsByStageIdAndOnBehalfOf(stage.getId(), authority.onBehalfOf()))) {
            throw ApiException.conflict("already_decided", "A decision has already been recorded for this stage");
        }
        if (!"APPROVE".equals(d.action()) && (d.comment() == null || d.comment().isBlank())) {
            throw ApiException.badRequest("comment_required", "A comment is required to reject or return a request");
        }
        ApprovalEffectHandler hook = handlers.get(r.getRequestType());
        if (hook != null) hook.beforeDecision(r, d.action(), "APPROVE".equals(d.action()) && wouldComplete(r, stage));
        try {
            record(r, stage.getId(), d.action(), d.comment(), ctx.userId(), authority.onBehalfOf());
            decisions.flush();
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("already_decided", "A decision has already been recorded for this stage");
        }
        Instant now = Instant.now();
        TemplateSnapshot snapshot = snapshot(r);
        switch (d.action()) {
            case "APPROVE" -> {
                stage.setApprovals(stage.getApprovals() + 1);
                if (stage.getApprovals() >= stage.getQuorum()) {
                    stage.setStatus(RequestStage.APPROVED);
                    stage.setCompletedAt(now);
                }
                stages.save(stage);
                boolean groupDone = stages.findByRequestIdAndRoundAndSeq(r.getId(), r.getRound(), stage.getSeq()).stream()
                        .allMatch(s -> RequestStage.APPROVED.equals(s.getStatus()) || RequestStage.SKIPPED.equals(s.getStatus()));
                if (groupDone) activateNext(r, snapshot, stage.getSeq());
            }
            case "REJECT" -> {
                closeStage(stage, RequestStage.REJECTED, now);
                cancelOpenStages(r);
                complete(r, ApprovalRequest.Status.REJECTED);
            }
            case "RETURN" -> {
                closeStage(stage, RequestStage.RETURNED, now);
                cancelOpenStages(r);
                r.setStatus(ApprovalRequest.Status.RETURNED);
                r.setCurrentSeq(null);
                ApprovalEffectHandler h = handlers.get(r.getRequestType());
                if (h != null) h.onReturned(r);
                notifications.notify(r.getRequesterId(), "approval", "Returned for changes: " + r.getTitle(),
                        d.comment(), "/requests/" + r.getId());
            }
            default -> throw ApiException.badRequest("invalid_action", "Unknown action");
        }
        audit.record("request." + d.action().toLowerCase(), ENTITY, r.getId(), stage.getName() + ": " + r.getTitle(),
                d.comment() == null ? Map.of("stage", stage.getName()) : Map.of("stage", stage.getName(), "comment", d.comment()),
                authority.onBehalfOf());
        return requests.save(r);
    }

    /** True when one more approval on this stage would finish the request (no other open or later stages). */
    private boolean wouldComplete(ApprovalRequest r, RequestStage stage) {
        if (stage.getApprovals() + 1 < stage.getQuorum()) return false;
        return stages.findByRequestIdAndRound(r.getId(), r.getRound()).stream()
                .filter(s -> !s.getId().equals(stage.getId()))
                .noneMatch(s -> RequestStage.WAITING.equals(s.getStatus()) || RequestStage.PENDING.equals(s.getStatus()));
    }

    /** Creates and immediately submits a request for the current user (domain modules). */
    public ApprovalRequest submitForSubject(String type, String title, UUID departmentId, BigDecimal amount, Object payload,
                                            String subjectType, UUID subjectId) {
        ApprovalRequest r = createForSubject(type, title, departmentId, amount, payload, subjectType, subjectId);
        return submit(r.getId());
    }

    /** Cancels a request on behalf of its owning domain record (e.g. leave withdrawn), if still open. */
    public void cancelForSubject(UUID requestId, String reason) {
        ApprovalRequest r = lock(requestId);
        if (EnumSet.of(ApprovalRequest.Status.DRAFT, ApprovalRequest.Status.PENDING, ApprovalRequest.Status.RETURNED)
                .contains(r.getStatus())) {
            cancelOpenStages(r);
            r.setStatus(ApprovalRequest.Status.CANCELLED);
            r.setCompletedAt(Instant.now());
            r.setCurrentSeq(null);
            record(r, null, "CANCEL", reason, currentUser.findId().orElse(null), null);
            requests.save(r);
        }
    }

    private void closeStage(RequestStage s, String status, Instant now) {
        s.setStatus(status);
        s.setCompletedAt(now);
        stages.save(s);
    }

    private void cancelOpenStages(ApprovalRequest r) {
        Instant now = Instant.now();
        for (RequestStage s : stages.findByRequestIdAndRound(r.getId(), r.getRound())) {
            if (RequestStage.PENDING.equals(s.getStatus()) || RequestStage.WAITING.equals(s.getStatus())) {
                s.setStatus(RequestStage.CANCELLED);
                s.setCompletedAt(now);
                stages.save(s);
            }
        }
    }

    private void complete(ApprovalRequest r, ApprovalRequest.Status status) {
        r.setStatus(status);
        r.setCompletedAt(Instant.now());
        r.setCurrentSeq(null);
        ApprovalEffectHandler h = handlers.get(r.getRequestType());
        if (status == ApprovalRequest.Status.APPROVED) {
            if (!r.isEffectApplied()) {
                if (h != null) h.onApproved(r);
                r.setEffectApplied(true);
            }
        } else if (status == ApprovalRequest.Status.REJECTED && h != null) {
            h.onRejected(r);
        }
        notifications.notify(r.getRequesterId(), "approval",
                (status == ApprovalRequest.Status.APPROVED ? "Approved: " : "Rejected: ") + r.getTitle(),
                label(r.getRequestType()) + " request " + status.name().toLowerCase(), "/requests/" + r.getId());
        notifications.emailUser(r.getRequesterId(), "Request " + status.name().toLowerCase() + ": " + r.getTitle(),
                "Your " + label(r.getRequestType()) + " request \"" + r.getTitle() + "\" was " + status.name().toLowerCase()
                        + ".\n\nDetails: " + props.baseUrl() + "/requests/" + r.getId());
    }

    private record Authority(RequestStage stage, UUID onBehalfOf) {
    }

    /** The pending stage the user may decide, directly or through an active delegation. */
    private Optional<Authority> authorityFor(AuthContext ctx, ApprovalRequest r, UUID stageId) {
        if (r.getStatus() != ApprovalRequest.Status.PENDING) return Optional.empty();
        List<RequestStage> pending = stages.findByRequestIdAndRound(r.getId(), r.getRound()).stream()
                .filter(s -> RequestStage.PENDING.equals(s.getStatus()))
                .filter(s -> stageId == null || s.getId().equals(stageId))
                .toList();
        for (RequestStage s : pending) {
            if (canAct(ctx, r, s) && !decisions.existsByStageIdAndActorId(s.getId(), ctx.userId())) {
                return Optional.of(new Authority(s, null));
            }
        }
        Instant now = Instant.now();
        for (Delegation d : delegations.findActiveForDelegate(ctx.userId(), now)) {
            if (!d.covers(r.getRequestType())) continue;
            AuthContext delegator = currentUser.load(d.getDelegatorId());
            for (RequestStage s : pending) {
                if (canAct(delegator, r, s) && !decisions.existsByStageIdAndOnBehalfOf(s.getId(), d.getDelegatorId())
                        && !decisions.existsByStageIdAndActorId(s.getId(), d.getDelegatorId())) {
                    return Optional.of(new Authority(s, d.getDelegatorId()));
                }
            }
        }
        return Optional.empty();
    }

    private boolean canAct(AuthContext ctx, ApprovalRequest r, RequestStage s) {
        if (!ctx.has("approvals.decide")) return false;
        return switch (s.getApproverScope()) {
            case "NAMED_USER" -> ctx.userId().equals(s.getNamedUserId());
            case "COLLEGE" -> ctx.hasRole(s.getApproverRole());
            case "DEPARTMENT" -> r.getDepartmentId() != null && ctx.hasRoleInDepartment(s.getApproverRole(), r.getDepartmentId());
            default -> {
                StageApproverResolver resolver = resolvers.get(s.getApproverScope());
                yield resolver != null && resolver.approvers(r, s.getApproverRole()).contains(ctx.userId());
            }
        };
    }

    // =================================================================== requester actions

    public ApprovalRequest revise(UUID id, ReviseRequest req) {
        ApprovalRequest r = lock(id);
        UUID me = currentUser.id();
        if (!r.getRequesterId().equals(me)) throw ApiException.forbidden("Only the requester can revise");
        if (!req.version().equals(r.getVersion())) throw ApiException.conflict("concurrent_modification", "Reload and try again");
        if (r.getStatus() != ApprovalRequest.Status.DRAFT && r.getStatus() != ApprovalRequest.Status.RETURNED) {
            throw ApiException.rule("invalid_state", "Only draft or returned requests can be revised");
        }
        if (req.payload() != null && !req.payload().isBlank()) {
            try {
                json.readTree(req.payload());
            } catch (Exception e) {
                throw ApiException.badRequest("invalid_payload", "Request details must be valid JSON");
            }
        }
        r.setTitle(req.title().trim());
        r.setAmount(req.amount());
        r.setCurrency(req.amount() == null ? null : props.currency());
        r.setPayload(req.payload());
        r.setRevision(r.getRevision() + 1);
        saveVersion(r, me, req.note());
        audit.record("request.revise", ENTITY, r.getId(), "Revision " + r.getRevision());
        return requests.save(r);
    }

    public ApprovalRequest cancel(UUID id, String reason) {
        ApprovalRequest r = lock(id);
        if (!r.getRequesterId().equals(currentUser.id())) throw ApiException.forbidden("Only the requester can cancel");
        if (EnumSet.of(ApprovalRequest.Status.APPROVED, ApprovalRequest.Status.REJECTED, ApprovalRequest.Status.CANCELLED,
                ApprovalRequest.Status.REVOKED).contains(r.getStatus())) {
            throw ApiException.rule("invalid_state", "This request can no longer be cancelled");
        }
        cancelOpenStages(r);
        r.setStatus(ApprovalRequest.Status.CANCELLED);
        r.setCompletedAt(Instant.now());
        r.setCurrentSeq(null);
        record(r, null, "CANCEL", reason, currentUser.id(), null);
        ApprovalEffectHandler h = handlers.get(r.getRequestType());
        if (h != null) h.onCancelled(r);
        audit.record("request.cancel", ENTITY, r.getId(), reason);
        return requests.save(r);
    }

    /** Authorized revocation of an approved request; the domain handler reverses or flags the effect. */
    public ApprovalRequest revoke(UUID id, String reason) {
        AuthContext ctx = currentUser.get();
        if (!ctx.hasAnyRole("PRINCIPAL", "SUPER_ADMIN")) throw ApiException.forbidden("Only the principal can revoke approvals");
        ApprovalRequest r = lock(id);
        if (r.getStatus() != ApprovalRequest.Status.APPROVED) throw ApiException.rule("invalid_state", "Only approved requests can be revoked");
        if (r.getRequesterId().equals(ctx.userId())) throw ApiException.forbidden("You cannot revoke your own request");
        r.setStatus(ApprovalRequest.Status.REVOKED);
        r.setCompletedAt(Instant.now());
        record(r, null, "REVOKE", reason, ctx.userId(), null);
        ApprovalEffectHandler h = handlers.get(r.getRequestType());
        if (h != null) h.onRevoked(r);
        notifications.notify(r.getRequesterId(), "approval", "Approval revoked: " + r.getTitle(), reason, "/requests/" + r.getId());
        audit.record("request.revoke", ENTITY, r.getId(), reason);
        return requests.save(r);
    }

    public void comment(UUID id, String comment) {
        ApprovalRequest r = requests.findById(id).orElseThrow(() -> ApiException.notFound("Request"));
        ensureVisible(currentUser.get(), r);
        record(r, null, "COMMENT", comment, currentUser.id(), null);
        if (!r.getRequesterId().equals(currentUser.id())) {
            notifications.notify(r.getRequesterId(), "approval", "New comment on " + r.getTitle(), comment, "/requests/" + r.getId());
        }
    }

    // =================================================================== queries

    @Transactional(readOnly = true)
    public PageResponse<RequestSummary> mine(String type, String status, Integer page, Integer size) {
        UUID me = currentUser.id();
        var pageable = Paging.of(page, size, null, Set.of(), Sort.by(Sort.Direction.DESC, "createdAt"));
        ApprovalRequest.Status st = status == null || status.isBlank() ? null : ApprovalRequest.Status.valueOf(status);
        var result = requests.findMine(me, blankToNull(type), st, pageable);
        Map<UUID, String> names = names(result.getContent());
        return PageResponse.of(result, r -> summary(r, names));
    }

    /** Pending stages the current user can act on, directly or as a delegate. */
    @Transactional(readOnly = true)
    public List<InboxItem> inbox() {
        AuthContext ctx = currentUser.get();
        Instant now = Instant.now();
        Map<UUID, InboxItem> items = new LinkedHashMap<>();
        List<AuthContext> actingAs = new ArrayList<>();
        actingAs.add(ctx);
        Map<UUID, Delegation> delegationByDelegator = new HashMap<>();
        for (Delegation d : delegations.findActiveForDelegate(ctx.userId(), now)) {
            actingAs.add(currentUser.load(d.getDelegatorId()));
            delegationByDelegator.put(d.getDelegatorId(), d);
        }
        Set<String> roles = new HashSet<>();
        actingAs.forEach(a -> roles.addAll(a.roleCodes()));
        List<RequestStage> pending = new ArrayList<>(roles.isEmpty() ? List.of() : stages.findPendingForRoles(roles));
        pending.addAll(stages.findPendingNamed(ctx.userId()));
        Map<UUID, ApprovalRequest> reqs = requests.findByIdIn(pending.stream().map(RequestStage::getRequestId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(ApprovalRequest::getId, Function.identity()));
        Map<UUID, String> names = names(reqs.values());
        for (RequestStage s : pending) {
            ApprovalRequest r = reqs.get(s.getRequestId());
            if (r == null || r.getStatus() != ApprovalRequest.Status.PENDING || r.getRound() != s.getRound()) continue;
            if (items.containsKey(s.getId())) continue;
            for (AuthContext a : actingAs) {
                boolean self = a.userId().equals(ctx.userId());
                if (r.getRequesterId().equals(a.userId()) || r.getRequesterId().equals(ctx.userId())) continue;
                if (!self && !delegationByDelegator.get(a.userId()).covers(r.getRequestType())) continue;
                if (!canAct(a, r, s)) continue;
                if (decisions.existsByStageIdAndActorId(s.getId(), ctx.userId())
                        || decisions.existsByStageIdAndActorId(s.getId(), a.userId())
                        || decisions.existsByStageIdAndOnBehalfOf(s.getId(), a.userId())) continue;
                items.put(s.getId(), new InboxItem(summary(r, names), stageView(s), self ? null : a.userId(),
                        self ? null : a.displayName(), s.getDueAt() != null && s.getDueAt().isBefore(now)));
                break;
            }
        }
        return items.values().stream().sorted(Comparator.comparing((InboxItem i) -> i.request().submittedAt(),
                Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    @Transactional(readOnly = true)
    public RequestDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        ApprovalRequest r = requests.findById(id).orElseThrow(() -> ApiException.notFound("Request"));
        ensureVisible(ctx, r);
        return detailOf(ctx, r);
    }

    public RequestDetail detailOf(AuthContext ctx, ApprovalRequest r) {
        Map<UUID, String> names = names(List.of(r));
        List<RequestDecision> history = decisions.findByRequestIdOrderByCreatedAtAsc(r.getId());
        Set<UUID> people = new HashSet<>();
        history.forEach(h -> {
            if (h.getActorId() != null) people.add(h.getActorId());
            if (h.getOnBehalfOf() != null) people.add(h.getOnBehalfOf());
        });
        Map<UUID, String> userNames = userNames(people);
        List<String> actions = new ArrayList<>();
        UUID actionable = null;
        UUID onBehalf = null;
        boolean requester = r.getRequesterId().equals(ctx.userId());
        if (requester) {
            if (r.getStatus() == ApprovalRequest.Status.DRAFT || r.getStatus() == ApprovalRequest.Status.RETURNED) {
                actions.addAll(List.of("REVISE", "SUBMIT", "CANCEL"));
            } else if (r.getStatus() == ApprovalRequest.Status.PENDING) {
                actions.add("CANCEL");
            }
        } else {
            Optional<Authority> a = authorityFor(ctx, r, null);
            if (a.isPresent()) {
                actions.addAll(List.of("APPROVE", "REJECT", "RETURN"));
                actionable = a.get().stage().getId();
                onBehalf = a.get().onBehalfOf();
            }
            if (r.getStatus() == ApprovalRequest.Status.APPROVED && ctx.hasAnyRole("PRINCIPAL", "SUPER_ADMIN")) {
                actions.add("REVOKE");
            }
        }
        actions.add("COMMENT");
        return new RequestDetail(summary(r, names), r.getPayload(), r.getSubjectType(), r.getSubjectId(), snapshot(r),
                stages.findByRequestIdOrderByRoundAscSeqAsc(r.getId()).stream().map(ApprovalService::stageView).toList(),
                history.stream().map(h -> new DecisionView(h.getId(), h.getStageId(), h.getActorId(),
                        h.getActorId() == null ? "System" : userNames.get(h.getActorId()), h.getOnBehalfOf(),
                        userNames.get(h.getOnBehalfOf()), h.getAction(), h.getComment(), h.getRevision(),
                        h.getCreatedAt())).toList(),
                versions.findByRequestIdOrderByRevisionAsc(r.getId()).stream().map(v -> new VersionView(v.getRevision(),
                        v.getTitle(), v.getAmount(), v.getPayload(), v.getNote(), v.getCreatedBy(), v.getCreatedAt())).toList(),
                actions, actionable, onBehalf);
    }

    /** Requester, anyone who acted, current/past eligible approvers, and approval administrators may view. */
    public void ensureVisible(AuthContext ctx, ApprovalRequest r) {
        if (canView(ctx, r)) return;
        throw ApiException.forbidden("You cannot view this request");
    }

    public boolean canView(AuthContext ctx, ApprovalRequest r) {
        if (r.getRequesterId().equals(ctx.userId()) || ctx.has("approvals.templates")) return true;
        if (decisions.findByRequestIdOrderByCreatedAtAsc(r.getId()).stream()
                .anyMatch(d -> ctx.userId().equals(d.getActorId()) || ctx.userId().equals(d.getOnBehalfOf()))) return true;
        if (stages.findByRequestIdOrderByRoundAscSeqAsc(r.getId()).stream()
                .filter(s -> !RequestStage.WAITING.equals(s.getStatus()))
                .anyMatch(s -> canAct(ctx, r, s))) return true;
        return r.getStatus() == ApprovalRequest.Status.PENDING && authorityFor(ctx, r, null).isPresent();
    }

    @Transactional(readOnly = true)
    public ApprovalRequest get(UUID id) {
        return requests.findById(id).orElseThrow(() -> ApiException.notFound("Request"));
    }

    @Transactional(readOnly = true)
    public Optional<ApprovalRequest> latestForSubject(String subjectType, UUID subjectId) {
        return requests.findBySubjectTypeAndSubjectIdOrderByCreatedAtDesc(subjectType, subjectId).stream().findFirst();
    }

    // =================================================================== escalation

    /** Alerts escalation roles about overdue stages. Never approves. Returns the number escalated. */
    public int escalateOverdue() {
        int n = 0;
        Instant now = Instant.now();
        for (RequestStage s : stages.findOverdue(now)) {
            ApprovalRequest r = requests.findById(s.getRequestId()).orElse(null);
            if (r == null || r.getStatus() != ApprovalRequest.Status.PENDING) continue;
            s.setEscalatedAt(now);
            stages.save(s);
            String role = s.getEscalateToRole() != null ? s.getEscalateToRole() : "PRINCIPAL";
            record(r, s.getId(), "ESCALATE", "Overdue since " + s.getDueAt() + "; alerted " + role, null, null);
            notifications.notifyRole(role, "COLLEGE".equals(s.getApproverScope()) ? null : r.getDepartmentId(), "approval",
                    "Overdue approval: " + r.getTitle(), s.getName() + " is past its due time", "/approvals/" + r.getId());
            notifications.notifyAll(candidates(r, s), "approval", "Reminder: approval overdue",
                    r.getTitle() + " is waiting for your decision", "/approvals/" + r.getId());
            n++;
        }
        return n;
    }

    // =================================================================== helpers

    private ApprovalRequest lock(UUID id) {
        return requests.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Request"));
    }

    private void record(ApprovalRequest r, UUID stageId, String action, String comment, UUID actor, UUID onBehalfOf) {
        RequestDecision d = new RequestDecision();
        d.setRequestId(r.getId());
        d.setStageId(stageId);
        d.setActorId(actor);
        d.setOnBehalfOf(onBehalfOf);
        d.setAction(action);
        d.setComment(comment);
        d.setRevision(r.getRevision());
        decisions.save(d);
    }

    private void saveVersion(ApprovalRequest r, UUID by, String note) {
        RequestVersion v = new RequestVersion();
        v.setRequestId(r.getId());
        v.setRevision(r.getRevision());
        v.setTitle(r.getTitle());
        v.setAmount(r.getAmount());
        v.setPayload(r.getPayload());
        v.setNote(note);
        v.setCreatedBy(by);
        versions.save(v);
    }

    private int countAttachments(UUID requestId) {
        Integer n = jdbc.queryForObject("select count(*) from stored_files where linked_entity_type = ? and linked_entity_id = ? and deleted_at is null",
                Integer.class, ENTITY, requestId);
        return n == null ? 0 : n;
    }

    private Map<UUID, String> names(Collection<ApprovalRequest> list) {
        Set<UUID> ids = new HashSet<>();
        list.forEach(r -> {
            ids.add(r.getRequesterId());
            if (r.getDepartmentId() != null) ids.add(r.getDepartmentId());
        });
        Map<UUID, String> names = new HashMap<>(userNames(ids));
        if (!ids.isEmpty()) {
            jdbc.query("select id, name from departments", rs -> {
                names.put((UUID) rs.getObject(1), rs.getString(2));
            });
        }
        return names;
    }

    private Map<UUID, String> userNames(Collection<UUID> ids) {
        Map<UUID, String> names = new HashMap<>();
        List<UUID> list = ids.stream().filter(Objects::nonNull).toList();
        if (list.isEmpty()) return names;
        String in = String.join(",", Collections.nCopies(list.size(), "?"));
        jdbc.query("select id, display_name from users where id in (" + in + ")", rs -> {
            names.put((UUID) rs.getObject(1), rs.getString(2));
        }, list.toArray());
        return names;
    }

    private RequestSummary summary(ApprovalRequest r, Map<UUID, String> names) {
        String currentStage = null;
        if (r.getStatus() == ApprovalRequest.Status.PENDING && r.getCurrentSeq() != null) {
            currentStage = stages.findByRequestIdAndRoundAndSeq(r.getId(), r.getRound(), r.getCurrentSeq()).stream()
                    .filter(s -> RequestStage.PENDING.equals(s.getStatus())).map(RequestStage::getName)
                    .collect(Collectors.joining(", "));
        }
        return new RequestSummary(r.getId(), r.getRequestType(), r.getTitle(), r.getRequesterId(),
                names.get(r.getRequesterId()), r.getDepartmentId(), names.get(r.getDepartmentId()), r.getAmount(),
                r.getCurrency(), r.getStatus().name(), r.getCurrentSeq(), currentStage, r.getSubmittedAt(),
                r.getCompletedAt(), r.getCreatedAt(), r.getVersion());
    }

    static StageView stageView(RequestStage s) {
        return new StageView(s.getId(), s.getRound(), s.getSeq(), s.getName(), s.getApproverRole(), s.getApproverScope(),
                s.getQuorum(), s.getApprovals(), s.getStatus(), s.getDueAt(), s.getActivatedAt(), s.getCompletedAt(),
                s.getEscalatedAt());
    }

    static String label(String type) {
        return type.replace('_', ' ').toLowerCase();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
