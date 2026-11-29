package com.college.exams;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** MARK_REVISION approval effects and exam dashboard tiles. */
@Component
public class ExamSupport implements ApprovalEffectHandler, DashboardContributor {

    private final MarksService marks;
    private final JdbcTemplate jdbc;

    public ExamSupport(@Lazy MarksService marks, JdbcTemplate jdbc) {
        this.marks = marks;
        this.jdbc = jdbc;
    }

    @Override
    public String requestType() {
        return MarksService.REVISION_TYPE;
    }

    @Override
    public void onApproved(ApprovalRequest request) {
        apply(request, "APPROVED");
    }

    @Override
    public void onRejected(ApprovalRequest request) {
        apply(request, "REJECTED");
    }

    @Override
    public void onCancelled(ApprovalRequest request) {
        apply(request, "CANCELLED");
    }

    private void apply(ApprovalRequest request, String outcome) {
        if (MarksService.REVISION_SUBJECT.equals(request.getSubjectType()) && request.getSubjectId() != null) {
            marks.onRevisionDecision(request.getSubjectId(), outcome);
        }
    }

    @Override
    public int order() {
        return 45;
    }

    @Override
    public void contribute(AuthContext ctx, Dashboard d) {
        jdbc.queryForList("select id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().ifPresent(staff -> {
            Integer toEnter = jdbc.queryForObject("""
                    select count(*) from exam_papers p join course_offerings o on o.id = p.offering_id join exams e on e.id = p.exam_id
                    where o.staff_id = ? and e.status = 'MARKS_ENTRY' and p.status = 'MARKS_ENTRY'
                    """, Integer.class, staff);
            if (toEnter != null && toEnter > 0) d.alertTile("marks-to-enter", "Marks to enter", toEnter, null, "/marks", true);
        });
        if (ctx.has("marks.moderate")) {
            var scope = ctx.departmentScope("marks.moderate");
            Integer toModerate = jdbc.queryForObject("""
                    select count(*) from exam_papers p join subjects s on s.id = p.subject_id where p.status = 'SUBMITTED'
                      and (cast(? as uuid[]) is null or s.department_id = any(cast(? as uuid[])))
                    """, Integer.class, scope == null ? null : scope.toArray(new UUID[0]), scope == null ? null : scope.toArray(new UUID[0]));
            if (toModerate != null && toModerate > 0) d.alertTile("marks-to-moderate", "Marks to moderate", toModerate, null, "/marks", true);
        }
        if (ctx.has("exams.manage")) {
            Integer reval = jdbc.queryForObject("select count(*) from revaluation_requests where status = 'REQUESTED'", Integer.class);
            d.alertTile("revaluations", "Revaluation requests", reval, null, "/exams/revaluations", reval != null && reval > 0);
        }
        jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().ifPresent(student -> {
            Integer published = jdbc.queryForObject("""
                    select count(distinct r.exam_id) from exam_results r join exams e on e.id = r.exam_id
                    where r.student_id = ? and r.current and e.status = 'PUBLISHED'
                    """, Integer.class, student);
            if (published != null && published > 0) d.tile("my-results", "Published results", published, null, "/results");
        });
    }
}
