package com.college.approvals.domain;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Time-limited, scoped and audited authority to act on behalf of another user. */
@Getter
@Setter
@Entity
@Table(name = "delegations")
public class Delegation extends AppendOnlyEntity {

    public static final String SCOPE_APPROVALS = "APPROVALS";
    public static final String SCOPE_APPOINTMENTS = "APPOINTMENTS";

    @Column(name = "delegator_id", nullable = false)
    private UUID delegatorId;

    @Column(name = "delegate_id", nullable = false)
    private UUID delegateId;

    @Column(nullable = false)
    private String scope;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_to", nullable = false)
    private Instant validTo;

    private String reason;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    public boolean isActive(Instant now) {
        return revokedAt == null && !now.isBefore(validFrom) && now.isBefore(validTo);
    }

    /** Approval delegations cover all request types; otherwise the scope names one request type or capability. */
    public boolean covers(String scopeOrType) {
        return scope.equals(scopeOrType) || (SCOPE_APPROVALS.equals(scope) && !SCOPE_APPOINTMENTS.equals(scopeOrType));
    }
}
