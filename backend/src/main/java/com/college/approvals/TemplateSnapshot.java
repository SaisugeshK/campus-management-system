package com.college.approvals;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Immutable copy of the workflow template taken at first submission; later template edits don't affect it. */
public record TemplateSnapshot(UUID templateId, String name, int templateVersion, int requiredAttachments,
                               List<StageSpec> stages) {

    public record StageSpec(int seq, String name, String approverRole, String approverScope, UUID namedUserId,
                            int quorum, int dueHours, String escalateToRole, BigDecimal minAmount) {
    }
}
