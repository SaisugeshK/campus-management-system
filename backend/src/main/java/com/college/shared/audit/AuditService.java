package com.college.shared.audit;

import com.college.shared.security.CurrentUser;
import com.college.shared.web.CorrelationIdFilter;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Records audit events in the caller's transaction, so the audit trail commits or rolls back with the change.
 * Sensitive keys are redacted from details.
 */
@Service
public class AuditService {

    private static final Set<String> REDACT = Set.of("password", "token", "secret", "otp", "passwordHash");

    private final EntityManager em;
    private final CurrentUser currentUser;
    private final JsonMapper json;

    public AuditService(EntityManager em, CurrentUser currentUser, JsonMapper json) {
        this.em = em;
        this.currentUser = currentUser;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, String summary) {
        record(action, entityType, entityId, summary, null, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, String summary, Map<String, ?> details) {
        record(action, entityType, entityId, summary, details, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, String summary, Map<String, ?> details,
                       UUID onBehalfOf) {
        AuditEvent e = new AuditEvent();
        e.setOccurredAt(Instant.now());
        e.setActorId(currentUser.findId().orElse(null));
        e.setOnBehalfOf(onBehalfOf);
        e.setAction(action);
        e.setEntityType(entityType);
        e.setEntityId(entityId == null ? null : entityId.toString());
        e.setSummary(summary == null ? null : truncate(summary, 500));
        if (details != null && !details.isEmpty()) {
            Map<String, Object> safe = new java.util.LinkedHashMap<>();
            details.forEach((k, v) -> safe.put(k, REDACT.contains(k) ? "[redacted]" : v));
            e.setDetails(json.writeValueAsString(safe));
        }
        e.setCorrelationId(CorrelationIdFilter.current());
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra) {
            HttpServletRequest req = sra.getRequest();
            e.setIpAddress(req.getRemoteAddr());
        }
        em.persist(e);
    }

    /** Variant for flows without an authenticated principal (login, public forms, schedulers). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAs(UUID actorId, String action, String entityType, Object entityId, String summary) {
        AuditEvent e = new AuditEvent();
        e.setOccurredAt(Instant.now());
        e.setActorId(actorId);
        e.setAction(action);
        e.setEntityType(entityType);
        e.setEntityId(entityId == null ? null : entityId.toString());
        e.setSummary(summary == null ? null : truncate(summary, 500));
        e.setCorrelationId(CorrelationIdFilter.current());
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes sra) {
            e.setIpAddress(sra.getRequest().getRemoteAddr());
        }
        em.persist(e);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
