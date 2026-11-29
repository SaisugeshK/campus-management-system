package com.college.leave;

import com.college.approvals.StageApproverResolver;
import com.college.approvals.domain.ApprovalRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** ADVISER approval stages resolve to the requesting student's active faculty adviser. */
@Component
public class AdviserApproverResolver implements StageApproverResolver {

    private final JdbcTemplate jdbc;

    public AdviserApproverResolver(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String scope() {
        return "ADVISER";
    }

    @Override
    public List<UUID> approvers(ApprovalRequest request, String approverRole) {
        return jdbc.queryForList("""
                select st.user_id from adviser_assignments a join staff st on st.id = a.staff_id
                join students s on s.id = a.student_id join users u on u.id = st.user_id and u.status = 'ACTIVE'
                where s.user_id = ? and a.active and st.user_id is not null
                """, UUID.class, request.getRequesterId());
    }
}
