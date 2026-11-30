package com.college.demo;

import com.college.certificates.CertificateService;
import com.college.mentoring.MentoringService;
import com.college.placements.PlacementService;
import com.college.quality.AccreditationService;
import com.college.quality.SurveyService;
import com.college.research.ResearchService;
import com.college.shared.security.AppUserDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Phase 5 (Track A) synthetic data through the real services: a counsellor account, mentoring meetings with a
 * follow-up, certificate requests (one issued, one waiting), research projects and publications, placement and
 * internship drives with an application, an open course-feedback survey, and accreditation evidence.
 */
@Component
public class Phase5Seed implements DemoSeedStep {

    private final MentoringService mentoring;
    private final CertificateService certificates;
    private final ResearchService research;
    private final PlacementService placements;
    private final SurveyService surveys;
    private final AccreditationService accreditation;

    public Phase5Seed(MentoringService mentoring, CertificateService certificates, ResearchService research, PlacementService placements,
                      SurveyService surveys, AccreditationService accreditation) {
        this.mentoring = mentoring;
        this.certificates = certificates;
        this.research = research;
        this.placements = placements;
        this.surveys = surveys;
        this.accreditation = accreditation;
    }

    @Override
    public String name() {
        return "phase5-academic-services";
    }

    @Override
    public int order() {
        return 32;
    }

    @Override
    public void apply(SeedSupport s) {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            s.grant(s.user("counsellor", "Chitra Counsellor"), "COUNSELLOR", null);
            mentoringData(s);
            certificateData(s);
            researchData(s);
            placementData(s);
            qualityData(s);
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void mentoringData(SeedSupport s) {
        JdbcTemplate jdbc = s.jdbc();
        // The adviser of the first student with low attendance, so the meeting has a reason.
        List<UUID[]> pairs = jdbc.query("""
                select a.student_id, sf.user_id from adviser_assignments a join staff sf on sf.id = a.staff_id join students st on st.id = a.student_id
                where a.active and st.email in ('ishaan.patel@college.example', 'tanvi.joshi@college.example') order by st.email
                """, (rs, i) -> new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)});
        for (UUID[] p : pairs) {
            String login = jdbc.queryForObject("select split_part(email, '@', 1) from users where id = ?", String.class, p[1]);
            as(s, login, () -> mentoring.recordMeeting(p[0], new MentoringService.MeetingInput(LocalDate.now().minusDays(6), "IN_PERSON",
                    "Reviewed attendance and the first internal assessment. Agreed a plan for Mathematics.",
                    "Attend Thursday tutorial hours; meet the Mathematics teacher about missed classes.",
                    "Seems unsure about the programme choice; revisit in two weeks.", LocalDate.now().plusDays(8))));
        }
    }

    private void certificateData(SeedSupport s) {
        CertificateService.RequestView issued = as(s, "aarav.kumar", () -> certificates.request(
                new CertificateService.RequestInput("BONAFIDE", "Opening a student bank account", 1)));
        as(s, "office", () -> certificates.issue(issued.id()));
        as(s, "tanvi.joshi", () -> certificates.request(new CertificateService.RequestInput("BONAFIDE", "Applying for a railway concession", 2)));
    }

    private void researchData(SeedSupport s) {
        ResearchService.ProjectView p = as(s, "anita.rao", () -> research.create(new ResearchService.ProjectInput(
                "Early warning signals for first-year attendance", "Uses timetable and attendance data to flag students early.", null,
                "State Council for Technical Education", new BigDecimal("350000"), LocalDate.now().minusMonths(4), LocalDate.now().plusMonths(20),
                false, null)));
        as(s, "anita.rao", () -> research.setStatus(p.id(), new ResearchService.StatusInput("ACTIVE")));
        UUID vikram = s.userByEmail("vikram.singh");
        as(s, "anita.rao", () -> research.addCollaborator(p.id(), new ResearchService.CollaboratorInput(vikram, null, null, "CO_INVESTIGATOR")));
        as(s, "anita.rao", () -> research.addPublication(new ResearchService.PublicationInput(p.id(), "CONFERENCE",
                "Predicting attendance shortfalls from timetable data", "A. Rao, V. Singh", "National Conference on Education Technology",
                LocalDate.now().getYear(), null, null, "Scopus")));
        as(s, "vikram.singh", () -> research.create(new ResearchService.ProjectInput("Student wellbeing and study habits survey",
                "Questionnaire study of first-year students; needs ethics clearance.", null, null, null, LocalDate.now().plusMonths(1), null, true, null)));
    }

    private void placementData(SeedSupport s) {
        UUID program = s.jdbc().queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
        PlacementService.Company c = as(s, "placement", () -> placements.saveCompany(null, new PlacementService.CompanyInput(
                "Example Software Labs", "Software", "https://software.example.com", "Neha Recruiter", "careers@software.example.com", null,
                "Visits every year for graduate engineers and interns")));
        PlacementService.Drive intern = as(s, "placement", () -> placements.saveDrive(null, new PlacementService.DriveInput(c.id(), "INTERNSHIP",
                "Summer internship 2027", "Software Engineering Intern", "Eight-week summer internship on web services.", "Bengaluru",
                new BigDecimal("25000"), null, null, null, Instant.now().plus(20, ChronoUnit.DAYS), LocalDate.now().plusDays(30), List.of(program), null)));
        as(s, "placement", () -> placements.setDriveStatus(intern.id(), new PlacementService.DriveStatusInput("OPEN")));
        as(s, "placement", () -> placements.saveDrive(null, new PlacementService.DriveInput(c.id(), "PLACEMENT", "Graduate engineer hiring",
                "Graduate Engineer Trainee", "Full-time role for graduating students.", "Pune", new BigDecimal("650000"), new BigDecimal("6.5"),
                0, null, Instant.now().plus(45, ChronoUnit.DAYS), LocalDate.now().plusDays(60), List.of(program), null)));
        as(s, "tanvi.joshi", () -> placements.apply(intern.id()));
    }

    private void qualityData(SeedSupport s) {
        UUID term = s.jdbc().queryForList("select id from terms where status = 'ACTIVE' order by start_date limit 1", UUID.class).stream().findFirst().orElse(null);
        if (term != null) {
            SurveyService.SurveyView v = as(s, "quality", () -> surveys.save(null, new SurveyService.SurveyInput("Mid-semester course feedback",
                    "Anonymous. Teachers see only averages for their own classes, after the survey closes.", "COURSE_FEEDBACK", "STUDENTS", term,
                    null, true, 3, Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(10, ChronoUnit.DAYS), List.of(
                    new SurveyService.QuestionInput("The teacher explains concepts clearly", "RATING", null, true),
                    new SurveyService.QuestionInput("Classes start and end on time", "RATING", null, true),
                    new SurveyService.QuestionInput("The pace of the course is", "CHOICE", "Too slow|About right|Too fast", true),
                    new SurveyService.QuestionInput("What would help you learn better?", "TEXT", null, false)), null)));
            as(s, "quality", () -> surveys.setStatus(v.id(), "OPEN"));
        }
        as(s, "quality", () -> accreditation.save(null, new AccreditationService.EvidenceInput("NAAC", "2.6.3",
                "Pass percentage of students", "Programme-wise results summary for the academic year.", "2025-26", null, "DRAFT", null)));
        as(s, "quality", () -> accreditation.save(null, new AccreditationService.EvidenceInput("NBA", "C5",
                "Faculty publications and research projects", "List of funded projects and publications with proofs.", "2025-26",
                s.dept("CSE"), "READY", null)));
    }

    private <T> T as(SeedSupport s, String login, Supplier<T> action) {
        UUID user = s.userByEmail(login);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserDetails(user, login + "@" + SeedSupport.DOMAIN, null, true), null, List.of()));
        return action.get();
    }
}
