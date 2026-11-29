package com.college.approvals;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class EscalationJob {

    private static final Logger log = LoggerFactory.getLogger(EscalationJob.class);

    private final ApprovalService approvals;

    public EscalationJob(ApprovalService approvals) {
        this.approvals = approvals;
    }

    @Scheduled(fixedDelayString = "${app.approvals.escalation-ms:900000}", initialDelay = 60000)
    public void run() {
        try {
            int n = approvals.escalateOverdue();
            if (n > 0) log.info("Escalated {} overdue approval stage(s)", n);
        } catch (Exception e) {
            log.warn("Escalation run failed: {}", e.getMessage());
        }
    }
}
