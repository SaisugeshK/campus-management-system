package com.college.approvals;

import com.college.approvals.ApprovalDtos.DelegationInput;
import com.college.approvals.ApprovalDtos.DelegationView;
import com.college.approvals.domain.Delegation;
import com.college.approvals.domain.DelegationRepository;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Time-limited, scoped delegations. Users delegate their own authority; administrators may set them up for others. */
@Service
@Transactional
public class DelegationService {

    private static final Duration MAX_LENGTH = Duration.ofDays(90);

    private final DelegationRepository delegations;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final JdbcTemplate jdbc;

    public DelegationService(DelegationRepository delegations, CurrentUser currentUser, AuditService audit,
                             NotificationService notifications, JdbcTemplate jdbc) {
        this.delegations = delegations;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<DelegationView> mine() {
        UUID me = currentUser.id();
        List<Delegation> list = delegations.findInvolving(me);
        return views(list);
    }

    public DelegationView create(DelegationInput in) {
        AuthContext ctx = currentUser.get();
        if (!in.delegatorId().equals(ctx.userId()) && !ctx.has("delegations.manage")) {
            throw ApiException.forbidden("You can only delegate your own authority");
        }
        if (in.delegatorId().equals(in.delegateId())) throw ApiException.badRequest("self_delegation", "Cannot delegate to yourself");
        if (!in.validTo().isAfter(in.validFrom())) throw ApiException.badRequest("invalid_dates", "End must be after start");
        if (Duration.between(in.validFrom(), in.validTo()).compareTo(MAX_LENGTH) > 0) {
            throw ApiException.badRequest("too_long", "Delegations are limited to 90 days");
        }
        Integer active = jdbc.queryForObject("select count(*) from users where id in (?, ?) and status = 'ACTIVE'",
                Integer.class, in.delegatorId(), in.delegateId());
        if (active == null || active < 2) throw ApiException.badRequest("inactive_user", "Both users must have active accounts");
        Delegation d = new Delegation();
        d.setDelegatorId(in.delegatorId());
        d.setDelegateId(in.delegateId());
        d.setScope(in.scope().trim().toUpperCase());
        d.setValidFrom(in.validFrom());
        d.setValidTo(in.validTo());
        d.setReason(in.reason());
        d.setCreatedBy(ctx.userId());
        d = delegations.save(d);
        audit.record("delegation.create", "Delegation", d.getId(), d.getScope() + " until " + d.getValidTo(),
                Map.of("delegator", d.getDelegatorId(), "delegate", d.getDelegateId()));
        notifications.notify(d.getDelegateId(), "delegation", "You have been given delegated authority",
                "Scope " + d.getScope() + " until " + d.getValidTo(), "/settings/delegations");
        return views(List.of(d)).get(0);
    }

    public DelegationView revoke(UUID id) {
        AuthContext ctx = currentUser.get();
        Delegation d = delegations.findById(id).orElseThrow(() -> ApiException.notFound("Delegation"));
        if (!d.getDelegatorId().equals(ctx.userId()) && !ctx.has("delegations.manage")) {
            throw ApiException.forbidden("Only the delegator can revoke this delegation");
        }
        if (d.getRevokedAt() == null) {
            d.setRevokedAt(Instant.now());
            delegations.save(d);
            audit.record("delegation.revoke", "Delegation", id, "Revoked");
        }
        return views(List.of(d)).get(0);
    }

    /** True when the delegate currently holds an active delegation from the delegator covering the scope. */
    @Transactional(readOnly = true)
    public boolean isDelegate(UUID delegateId, UUID delegatorId, String scope) {
        return delegations.findActiveForDelegate(delegateId, Instant.now()).stream()
                .anyMatch(d -> d.getDelegatorId().equals(delegatorId) && d.covers(scope));
    }

    /** Delegators who granted the user an active delegation for the scope. */
    @Transactional(readOnly = true)
    public List<UUID> delegatorsFor(UUID delegateId, String scope) {
        return delegations.findActiveForDelegate(delegateId, Instant.now()).stream()
                .filter(d -> d.covers(scope)).map(Delegation::getDelegatorId).distinct().toList();
    }

    private List<DelegationView> views(List<Delegation> list) {
        Map<UUID, String> names = new HashMap<>();
        jdbc.query("select id, display_name from users where id in (select delegator_id from delegations union select delegate_id from delegations)",
                rs -> {
                    names.put((UUID) rs.getObject(1), rs.getString(2));
                });
        Instant now = Instant.now();
        return list.stream().map(d -> new DelegationView(d.getId(), d.getDelegatorId(), names.get(d.getDelegatorId()),
                d.getDelegateId(), names.get(d.getDelegateId()), d.getScope(), d.getValidFrom(), d.getValidTo(), d.getReason(),
                d.getRevokedAt(), d.isActive(now))).toList();
    }
}
