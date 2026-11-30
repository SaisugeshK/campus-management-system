package com.college.demo;

import com.college.approvals.ApprovalDtos.DecisionRequest;
import com.college.approvals.ApprovalDtos.NewRequest;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.content.AchievementService;
import com.college.content.ContentDtos.*;
import com.college.content.PostService;
import com.college.events.EventService;
import com.college.events.EventService.AddParticipantsInput;
import com.college.events.EventService.ConsentInput;
import com.college.shared.security.AppUserDetails;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Phase 4 (Track A) synthetic data, created through the real services and approval routes: a published CSE circular
 * that students must acknowledge, a public college news item, a circular waiting for HOD review, verified and
 * pending achievements, and an approved industrial visit and tech fest with students on them.
 */
@Component
public class Phase4Seed implements DemoSeedStep {

    private final PostService posts;
    private final AchievementService achievements;
    private final EventService events;
    private final ApprovalService approvals;
    private final JsonMapper json;
    private final EntityManager em;

    public Phase4Seed(PostService posts, AchievementService achievements, EventService events, ApprovalService approvals, JsonMapper json,
                      EntityManager em) {
        this.posts = posts;
        this.achievements = achievements;
        this.events = events;
        this.approvals = approvals;
        this.json = json;
        this.em = em;
    }

    @Override
    public String name() {
        return "phase4-content-events";
    }

    @Override
    public int order() {
        return 31;
    }

    @Override
    public void apply(SeedSupport s) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            circulars(s);
            achievements(s);
            events(s);
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void circulars(SeedSupport s) {
        UUID cse = s.dept("CSE");
        PostDetail schedule = as(s, "anita.rao", () -> posts.create(new PostInput("CIRCULAR", "Internal assessment 2: schedule and seating",
                """
                        Internal Assessment 2 for all first-year B.Tech CSE sections will be held in the second week of next month.

                        • Papers start at 10:00; report to your hall by 09:45 with your ID card.
                        • Seating plans will be on the department notice board two days before.
                        • Students with attendance below 75% should meet their adviser this week.

                        Please acknowledge that you have read this circular.""",
                cse, true, false, null, null, List.of(new AudienceRule("DEPARTMENT", null, cse, null, null)), null, null)));
        approveAll(s, as(s, "anita.rao", () -> posts.submit(schedule.summary().id())).approvalRequestId());

        PostDetail news = as(s, "principal", () -> posts.create(new PostInput("NEWS", "Our students win the inter-university hackathon",
                """
                        A team of third-year CSE students won first prize at the regional inter-university hackathon with an app that
                        helps farmers plan irrigation. Congratulations to the team and their mentors.""",
                null, false, true, null, null, List.of(new AudienceRule("ALL", null, null, null, null)), null, null)));
        approveAll(s, as(s, "principal", () -> posts.submit(news.summary().id())).approvalRequestId());

        PostDetail pending = as(s, "meera.nair", () -> posts.create(new PostInput("CIRCULAR", "Mathematics tutorial hours from next week",
                "Extra tutorial hours for Engineering Mathematics I run every Thursday, 15:30–16:30, in room CSE-101.",
                cse, false, false, null, null, List.of(new AudienceRule("STUDENTS", null, null, null, null)), null, null)));
        as(s, "meera.nair", () -> posts.submit(pending.summary().id()));
    }

    private void achievements(SeedSupport s) {
        AchievementView cert = as(s, "anita.rao", () -> achievements.create(new AchievementInput("CERTIFICATION",
                "Certified Cloud Practitioner", "Example Cloud Academy", LocalDate.now().minusMonths(2),
                "Foundational cloud certification, completed alongside the department's cloud computing elective.",
                "https://certificates.example.org/verify/ANITA-2026", null)));
        as(s, "anita.rao", () -> achievements.submitForVerification(cert.id()));
        as(s, "hod.cse", () -> achievements.verify(cert.id(), new VerifyInput("VERIFY", null)));
        AchievementView proposed = as(s, "anita.rao", () -> achievements.requestPublication(cert.id(), new PublishInput(false)));
        approveAll(s, proposed.approvalRequestId());

        AchievementView fdp = as(s, "vikram.singh", () -> achievements.create(new AchievementInput("FDP",
                "Faculty development programme on outcome-based education", "State Technical University", LocalDate.now().minusWeeks(3),
                "Five-day FDP on writing course outcomes and mapping assessments.", "https://fdp.example.org/certificates/1182", null)));
        as(s, "vikram.singh", () -> achievements.submitForVerification(fdp.id()));
    }

    private void events(SeedSupport s) {
        JdbcTemplate jdbc = s.jdbc();
        UUID cse = s.dept("CSE");
        LocalDate visitDate = LocalDate.now().plusDays(18);
        UUID visit = request(s, "arjun.das", "INDUSTRIAL_VISIT", "Industrial visit: regional data centre", cse, 12000,
                Map.of("company", "Regional Data Centre", "location", "Hyderabad", "date", visitDate.toString(), "students", 40,
                        "transportRequired", true, "description", "See server operations, cooling and network design."));
        approveAll(s, visit);
        em.flush();
        UUID visitEvent = jdbc.queryForObject("select id from campus_events where request_id = ?", UUID.class, visit);
        List<UUID> students = jdbc.queryForList("""
                select s.id from students s where s.email in ('tanvi.joshi@college.example', 'aarav.kumar@college.example', 'ishaan.patel@college.example')
                order by s.roll_no
                """, UUID.class);
        as(s, "arjun.das", () -> events.addParticipants(visitEvent, new AddParticipantsInput(students, null)));
        as(s, "aarav.kumar", () -> events.consent(visitEvent, new ConsentInput(true)));

        LocalDate fest = LocalDate.now().plusDays(35);
        UUID festReq = request(s, "meera.nair", "EVENT", "TechFest: department technical festival", cse, 50000,
                Map.of("startDate", fest.toString(), "endDate", fest.plusDays(1).toString(), "venue", "Main auditorium",
                        "expectedParticipants", 300, "description", "Coding contest, project expo and two guest talks."));
        approveAll(s, festReq);
    }

    // ------------------------------------------------------------------ helpers

    private UUID request(SeedSupport s, String login, String type, String title, UUID dept, int amount, Map<String, Object> payload) {
        ApprovalRequest r = as(s, login, () -> approvals.create(new NewRequest(type, title, dept,
                new java.math.BigDecimal(amount), json.writeValueAsString(payload), true)));
        return r.getId();
    }

    /** Decides every pending stage as an eligible approver who is not the requester. */
    private void approveAll(SeedSupport s, UUID requestId) {
        JdbcTemplate jdbc = s.jdbc();
        for (int i = 0; i < 6; i++) {
            em.flush(); // the approval engine uses JPA; the queries below read through JDBC in the same transaction
            String status = jdbc.queryForObject("select status from approval_requests where id = ?", String.class, requestId);
            if (!"PENDING".equals(status)) return;
            UUID approver = jdbc.queryForList("""
                    select ur.user_id from request_stages st join approval_requests r on r.id = st.request_id
                    join roles ro on ro.code = st.approver_role join user_roles ur on ur.role_id = ro.id join users u on u.id = ur.user_id
                    where st.request_id = ? and st.status = 'PENDING' and ur.revoked_at is null and u.status = 'ACTIVE'
                      and ur.valid_from <= current_date and (ur.valid_to is null or ur.valid_to >= current_date) and ur.user_id <> r.requester_id
                      and (st.approver_scope <> 'DEPARTMENT' or ur.department_id is null or ur.department_id = r.department_id)
                    order by u.created_at limit 1
                    """, UUID.class, requestId).stream().findFirst().orElse(null);
            if (approver == null) return;
            asUser(s, approver, () -> approvals.decide(requestId, new DecisionRequest(null, "APPROVE", "Approved (demo data)", null)));
        }
    }

    private <T> T as(SeedSupport s, String login, Supplier<T> action) {
        return asUser(s, s.userByEmail(login), action);
    }

    private <T> T asUser(SeedSupport s, UUID user, Supplier<T> action) {
        String email = s.jdbc().queryForObject("select email from users where id = ?", String.class, user);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserDetails(user, email, null, true), null, List.of()));
        return action.get();
    }
}
