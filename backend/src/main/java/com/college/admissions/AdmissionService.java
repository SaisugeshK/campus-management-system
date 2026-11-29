package com.college.admissions;

import com.college.admissions.AdmissionDtos.*;
import com.college.identity.domain.User;
import com.college.identity.service.UserAdminService;
import com.college.notifications.NotificationService;
import com.college.organization.AcademicYear;
import com.college.organization.AcademicYearRepository;
import com.college.organization.Batch;
import com.college.organization.OrganizationService;
import com.college.organization.Program;
import com.college.organization.Section;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.security.RateLimiter;
import com.college.shared.sequence.SequenceService;
import com.college.shared.web.PageResponse;
import com.college.shared.web.Paging;
import com.college.students.Guardian;
import com.college.students.GuardianLink;
import com.college.students.GuardianLinkRepository;
import com.college.students.GuardianRepository;
import com.college.students.Student;
import com.college.students.StudentEnrollment;
import com.college.students.StudentEnrollmentRepository;
import com.college.students.StudentRepository;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Admissions workflow (PLAN.md 6.1): draft → submitted → under review (documents) → accepted (offer) / waitlisted /
 * rejected → offer accepted → enrolled, with returned-for-correction and withdrawal. Enrollment is one transaction
 * that creates the student, guardian, accounts and enrollment history; unique constraints prevent duplicates.
 */
@Service
@Transactional
public class AdmissionService {

    static final Map<String, Set<String>> ACTIONS = Map.of(
            "DRAFT", Set.of("EDIT", "SUBMIT", "WITHDRAW"),
            "RETURNED", Set.of("EDIT", "SUBMIT", "WITHDRAW"),
            "SUBMITTED", Set.of("START_REVIEW", "RETURN", "WITHDRAW"),
            "UNDER_REVIEW", Set.of("VERIFY_DOCUMENTS", "RETURN", "DECIDE", "WITHDRAW"),
            "WAITLISTED", Set.of("DECIDE", "WITHDRAW"),
            "ACCEPTED", Set.of("RECORD_OFFER_ACCEPTANCE", "WITHDRAW"),
            "OFFER_ACCEPTED", Set.of("ENROLL", "WITHDRAW"));

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AdmissionApplicationRepository applications;
    private final AdmissionEventRepository events;
    private final StudentRepository students;
    private final StudentEnrollmentRepository enrollments;
    private final GuardianRepository guardians;
    private final GuardianLinkRepository guardianLinks;
    private final AcademicYearRepository years;
    private final OrganizationService org;
    private final UserAdminService userAdmin;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SequenceService sequences;
    private final RateLimiter rateLimiter;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public AdmissionService(AdmissionApplicationRepository applications, AdmissionEventRepository events,
                            StudentRepository students, StudentEnrollmentRepository enrollments, GuardianRepository guardians,
                            GuardianLinkRepository guardianLinks, AcademicYearRepository years, OrganizationService org,
                            UserAdminService userAdmin, CurrentUser currentUser, AuditService audit,
                            NotificationService notifications, SequenceService sequences, RateLimiter rateLimiter,
                            Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.applications = applications;
        this.events = events;
        this.students = students;
        this.enrollments = enrollments;
        this.guardians = guardians;
        this.guardianLinks = guardianLinks;
        this.years = years;
        this.org = org;
        this.userAdmin = userAdmin;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.sequences = sequences;
        this.rateLimiter = rateLimiter;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponse<ApplicationSummary> search(String status, UUID programId, String q, Integer page, Integer size) {
        currentUser.require("admissions.view");
        var pageable = Paging.of(page, size, null, Set.of(), Sort.by(Sort.Direction.DESC, "createdAt"));
        var result = applications.search(blank(status), programId, Paging.like(q), pageable);
        Map<UUID, String> programs = lookups.programs(result.getContent().stream().map(AdmissionApplication::getProgramId).toList());
        return PageResponse.of(result, a -> summary(a, programs.get(a.getProgramId())));
    }

    @Transactional(readOnly = true)
    public ApplicationDetail detail(UUID id) {
        currentUser.require("admissions.view");
        return detailOf(get(id));
    }

    private ApplicationDetail detailOf(AdmissionApplication a) {
        AuthContext ctx = currentUser.get();
        List<AdmissionEvent> hist = events.findByApplicationIdOrderByCreatedAtAsc(a.getId());
        Map<UUID, String> names = lookups.users(hist.stream().map(AdmissionEvent::getActorId).toList());
        List<String> allowed = ACTIONS.getOrDefault(a.getStatus(), Set.of()).stream()
                .filter(action -> switch (action) {
                    case "DECIDE" -> ctx.has("admissions.decide");
                    case "ENROLL", "RECORD_OFFER_ACCEPTANCE" -> ctx.has("admissions.enroll");
                    default -> ctx.has("admissions.review");
                }).sorted().toList();
        return new ApplicationDetail(summary(a, lookups.programs(List.of(a.getProgramId())).get(a.getProgramId())), form(a),
                a.getReviewNotes(), a.getDecisionNotes(), a.getDecidedAt(), a.getOfferExpiresAt(), a.getTargetBatchId(),
                a.getTargetSectionId(), a.getStudentId(),
                hist.stream().map(e -> new EventView(e.getFromStatus(), e.getToStatus(),
                        e.getActorId() == null ? "Applicant" : names.get(e.getActorId()), e.getNote(), e.getCreatedAt())).toList(),
                allowed);
    }

    // ------------------------------------------------------------------ office actions

    public ApplicationDetail create(ApplicationRequest req, boolean submit) {
        currentUser.require("admissions.review");
        AdmissionApplication a = newApplication(req, "OFFICE");
        a.setCreatedBy(currentUser.id());
        a = applications.save(a);
        event(a, null, "DRAFT", "Created by office");
        audit.record("admission.create", "AdmissionApplication", a.getId(), a.getApplicationNo());
        if (submit) return transition(a.getId(), "SUBMIT", null);
        return detailOf(a);
    }

    public ApplicationDetail update(UUID id, ApplicationRequest req) {
        currentUser.require("admissions.review");
        AdmissionApplication a = lock(id);
        require(a, "EDIT");
        if (req.version() != null && !req.version().equals(a.getVersion())) {
            throw ApiException.conflict("concurrent_modification", "Application changed; reload");
        }
        apply(a, req);
        applications.save(a);
        audit.record("admission.update", "AdmissionApplication", id, a.getApplicationNo());
        return detailOf(a);
    }

    /** Simple state transitions that carry only an optional note. */
    public ApplicationDetail transition(UUID id, String action, String note) {
        AdmissionApplication a = lock(id);
        require(a, action);
        String from = a.getStatus();
        String to;
        switch (action) {
            case "SUBMIT" -> {
                currentUser.require("admissions.review");
                to = "SUBMITTED";
                a.setSubmittedAt(Instant.now());
            }
            case "START_REVIEW" -> {
                currentUser.require("admissions.review");
                to = "UNDER_REVIEW";
                a.setReviewedBy(currentUser.id());
            }
            case "RETURN" -> {
                currentUser.require("admissions.review");
                if (note == null || note.isBlank()) throw ApiException.badRequest("note_required", "Explain what needs correction");
                to = "RETURNED";
                a.setReviewNotes(note);
                notifications.email(a.getEmail(), "Your application " + a.getApplicationNo() + " needs correction",
                        "Dear " + a.getApplicantName() + ",\n\nPlease contact the admissions office to correct your application:\n" + note);
            }
            case "WITHDRAW" -> {
                currentUser.require("admissions.review");
                to = "WITHDRAWN";
            }
            case "RECORD_OFFER_ACCEPTANCE" -> {
                currentUser.require("admissions.enroll");
                ensureOfferValid(a);
                to = "OFFER_ACCEPTED";
            }
            default -> throw ApiException.badRequest("invalid_action", "Unknown action " + action);
        }
        a.setStatus(to);
        applications.save(a);
        event(a, from, to, note);
        audit.record("admission." + action.toLowerCase(), "AdmissionApplication", id, from + " → " + to);
        return detailOf(a);
    }

    public ApplicationDetail reviewDocuments(UUID id, DocumentReview req) {
        currentUser.require("admissions.review");
        AdmissionApplication a = lock(id);
        require(a, "VERIFY_DOCUMENTS");
        a.setDocumentsVerified(req.verified());
        a.setReviewNotes(req.notes());
        a.setReviewedBy(currentUser.id());
        applications.save(a);
        event(a, a.getStatus(), a.getStatus(), (req.verified() ? "Documents verified" : "Documents not verified")
                + (req.notes() == null ? "" : ": " + req.notes()));
        audit.record("admission.documents", "AdmissionApplication", id, req.verified() ? "verified" : "not verified");
        return detailOf(a);
    }

    public ApplicationDetail decide(UUID id, DecisionRequest req) {
        currentUser.require("admissions.decide");
        AdmissionApplication a = lock(id);
        require(a, "DECIDE");
        String from = a.getStatus();
        String to = switch (req.decision()) {
            case "ACCEPT" -> "ACCEPTED";
            case "REJECT" -> "REJECTED";
            default -> "WAITLISTED";
        };
        if ("WAITLISTED".equals(to) && "WAITLISTED".equals(from)) throw ApiException.rule("already_waitlisted", "Already waitlisted");
        a.setDecisionNotes(req.notes());
        a.setDecidedBy(currentUser.id());
        a.setDecidedAt(Instant.now());
        String program = org.program(a.getProgramId()).getName();
        if ("ACCEPTED".equals(to)) {
            if (!a.isDocumentsVerified()) throw ApiException.rule("documents_not_verified", "Verify documents before accepting");
            Batch batch = resolveTargetBatch(a, req.targetBatchId());
            if (req.targetSectionId() != null && !org.section(req.targetSectionId()).getBatchId().equals(batch.getId())) {
                throw ApiException.badRequest("section_mismatch", "Section does not belong to the target batch");
            }
            a.setTargetBatchId(batch.getId());
            a.setTargetSectionId(req.targetSectionId());
            int days = req.offerValidDays() == null ? 14 : req.offerValidDays();
            a.setOfferExpiresAt(Instant.now().plus(Duration.ofDays(days)));
            String token = newToken();
            a.setOfferTokenHash(hash(token));
            notifications.email(a.getEmail(), "Admission offer: " + program,
                    "Dear " + a.getApplicantName() + ",\n\nCongratulations! You have been offered admission to " + program
                            + ".\nPlease accept the offer within " + days + " days:\n" + props.baseUrl() + "/admission-offer?token=" + token
                            + "\n\nApplication number: " + a.getApplicationNo());
        } else if ("REJECTED".equals(to)) {
            notifications.email(a.getEmail(), "Your application " + a.getApplicationNo(),
                    "Dear " + a.getApplicantName() + ",\n\nWe regret that we are unable to offer you admission to " + program + " this year.");
        } else {
            notifications.email(a.getEmail(), "Your application " + a.getApplicationNo() + " is waitlisted",
                    "Dear " + a.getApplicantName() + ",\n\nYour application to " + program + " is on the waitlist. We will contact you if a seat becomes available.");
        }
        a.setStatus(to);
        applications.save(a);
        event(a, from, to, req.notes());
        audit.record("admission.decide", "AdmissionApplication", id, from + " → " + to);
        return detailOf(a);
    }

    /**
     * Enrolls an applicant who accepted the offer: creates the student (admission and roll numbers), guardian,
     * invited accounts and the first enrollment row, all in one transaction.
     */
    public EnrollResult enroll(UUID id) {
        currentUser.require("admissions.enroll");
        AdmissionApplication a = lock(id);
        require(a, "ENROLL");
        if (a.getStudentId() != null) throw ApiException.conflict("already_enrolled", "Applicant is already enrolled");
        Program program = org.program(a.getProgramId());
        Batch batch = a.getTargetBatchId() != null ? org.batch(a.getTargetBatchId()) : resolveTargetBatch(a, null);
        Section section = chooseSection(batch, a.getTargetSectionId());
        LocalDate today = LocalDate.now(props.zone());

        Student s = new Student();
        s.setAdmissionNo(sequences.format("ADM-" + today.getYear(), 5, sequences.next("admission_no." + today.getYear())));
        String shortCode = program.getCode().replaceFirst("^[A-Z]+-", "");
        s.setRollNo(sequences.format(shortCode + "-" + batch.getStartYear(), 3, sequences.next("roll_no." + batch.getId())));
        s.setFullName(a.getApplicantName());
        s.setEmail(a.getEmail());
        s.setPhone(a.getPhone());
        s.setDateOfBirth(a.getDateOfBirth());
        s.setGender(a.getGender());
        s.setAddress(a.getAddress());
        s.setCategory(a.getCategory());
        s.setProgramId(program.getId());
        s.setBatchId(batch.getId());
        s.setSectionId(section.getId());
        s.setCurrentTermNo(batch.getCurrentTermNo());
        s.setAdmissionDate(today);
        User studentUser = userAdmin.createInvitedAccount(a.getEmail(), a.getApplicantName(), a.getPhone(), "STUDENT", null, true);
        if (students.findByUserId(studentUser.getId()).isPresent()) {
            throw ApiException.conflict("account_has_student", "This email already belongs to an enrolled student");
        }
        s.setUserId(studentUser.getId());
        s = students.save(s);

        StudentEnrollment e = new StudentEnrollment();
        e.setStudentId(s.getId());
        e.setProgramId(program.getId());
        e.setBatchId(batch.getId());
        e.setSectionId(section.getId());
        e.setTermNo(s.getCurrentTermNo());
        e.setFromDate(today);
        e.setReason("ADMISSION");
        e.setNote("Application " + a.getApplicationNo());
        e.setCreatedBy(currentUser.id());
        enrollments.save(e);

        Guardian g = null;
        if (a.getGuardianEmail() != null && !a.getGuardianEmail().isBlank()) {
            User gu = userAdmin.createInvitedAccount(a.getGuardianEmail(), a.getGuardianName(), a.getGuardianPhone(), "GUARDIAN", null, true);
            g = guardians.findByUserId(gu.getId()).orElse(null);
            if (g == null) {
                g = new Guardian();
                g.setUserId(gu.getId());
            }
        }
        if (g == null) g = new Guardian();
        if (g.getFullName() == null) {
            g.setFullName(a.getGuardianName());
            g.setEmail(a.getGuardianEmail());
            g.setPhone(a.getGuardianPhone());
            g = guardians.save(g);
        }
        GuardianLink link = new GuardianLink();
        link.setGuardianId(g.getId());
        link.setStudentId(s.getId());
        link.setRelation(a.getGuardianRelation());
        link.setPrimary(true);
        guardianLinks.save(link);

        a.setStudentId(s.getId());
        a.setTargetSectionId(section.getId());
        String from = a.getStatus();
        a.setStatus("ENROLLED");
        applications.save(a);
        event(a, from, "ENROLLED", "Admission " + s.getAdmissionNo() + ", roll " + s.getRollNo());
        audit.record("admission.enroll", "AdmissionApplication", id, "Enrolled as " + s.getRollNo(),
                Map.of("studentId", s.getId(), "sectionId", section.getId()));
        return new EnrollResult(s.getId(), s.getAdmissionNo(), s.getRollNo(), section.getId(), section.getName());
    }

    /** Expires accepted offers that passed their deadline (scheduled). */
    public int expireOffers() {
        int n = 0;
        for (AdmissionApplication a : applications.findExpiredOffers(Instant.now())) {
            a.setStatus("OFFER_EXPIRED");
            applications.save(a);
            event(a, "ACCEPTED", "OFFER_EXPIRED", "Offer not accepted in time");
            n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ public (applicant) side

    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicPrograms() {
        return jdbc.queryForList("""
                select p.id, p.code, p.name, p.level, d.name as department from programs p
                join departments d on d.id = p.department_id where p.active order by p.name
                """);
    }

    public PublicStatus publicApply(ApplicationRequest req, String ip) {
        rateLimiter.hit("public-admission:" + ip, 5, Duration.ofHours(1));
        AdmissionApplication a = newApplication(req, "ONLINE");
        a.setStatus("SUBMITTED");
        a.setSubmittedAt(Instant.now());
        a = applications.save(a);
        event(a, null, "SUBMITTED", "Submitted online");
        audit.recordAs(null, "admission.public_submit", "AdmissionApplication", a.getId(), a.getApplicationNo());
        notifications.email(a.getEmail(), "Application received: " + a.getApplicationNo(),
                "Dear " + a.getApplicantName() + ",\n\nWe received your application " + a.getApplicationNo()
                        + ". Keep this number to check your status at " + props.baseUrl() + "/apply/status");
        notifications.notifyRole("OFFICE_STAFF", null, "admissions", "New online application",
                a.getApplicantName() + " · " + a.getApplicationNo(), "/admissions/" + a.getId());
        return publicStatusOf(a);
    }

    /** Minimal status for an applicant who knows both the application number and email; generic otherwise. */
    @Transactional(readOnly = true)
    public PublicStatus publicStatus(PublicStatusRequest req, String ip) {
        rateLimiter.hit("public-status:" + ip, 20, Duration.ofMinutes(15));
        AdmissionApplication a = applications.findByApplicationNo(req.applicationNo().trim().toUpperCase())
                .filter(x -> x.getEmail().equalsIgnoreCase(req.email().trim()))
                .orElseThrow(() -> ApiException.notFound("Application"));
        return publicStatusOf(a);
    }

    private PublicStatus publicStatusOf(AdmissionApplication a) {
        String message = switch (a.getStatus()) {
            case "SUBMITTED", "UNDER_REVIEW" -> "Your application is being reviewed.";
            case "RETURNED" -> "Please contact the admissions office to correct your application.";
            case "ACCEPTED" -> "You have an admission offer. Use the link in your email to accept it.";
            case "WAITLISTED" -> "You are on the waitlist.";
            case "REJECTED" -> "We are unable to offer admission this year.";
            case "OFFER_ACCEPTED" -> "Offer accepted. The admissions office will complete your enrollment.";
            case "ENROLLED" -> "You are enrolled. Check your email for the portal invitation.";
            case "OFFER_EXPIRED" -> "The admission offer has expired.";
            default -> "Status: " + a.getStatus().toLowerCase();
        };
        return new PublicStatus(a.getApplicationNo(), a.getApplicantName(), org.program(a.getProgramId()).getName(), a.getStatus(),
                message, "ACCEPTED".equals(a.getStatus()) ? a.getOfferExpiresAt() : null);
    }

    @Transactional(readOnly = true)
    public OfferView offer(String token) {
        AdmissionApplication a = byOfferToken(token);
        return new OfferView(a.getApplicationNo(), a.getApplicantName(), org.program(a.getProgramId()).getName(),
                a.getOfferExpiresAt(), a.getStatus());
    }

    public OfferView acceptOffer(String token) {
        AdmissionApplication a = byOfferToken(token);
        a = lock(a.getId());
        if (!"ACCEPTED".equals(a.getStatus())) throw ApiException.rule("offer_not_open", "This offer can no longer be accepted");
        ensureOfferValid(a);
        a.setStatus("OFFER_ACCEPTED");
        a.setOfferTokenHash(null); // single use
        applications.save(a);
        event(a, "ACCEPTED", "OFFER_ACCEPTED", "Accepted by applicant online");
        audit.recordAs(null, "admission.offer_accepted", "AdmissionApplication", a.getId(), a.getApplicationNo());
        notifications.notifyRole("OFFICE_STAFF", null, "admissions", "Offer accepted: " + a.getApplicantName(),
                "Ready for enrollment", "/admissions/" + a.getId());
        return new OfferView(a.getApplicationNo(), a.getApplicantName(), org.program(a.getProgramId()).getName(),
                a.getOfferExpiresAt(), a.getStatus());
    }

    // ------------------------------------------------------------------ helpers

    private AdmissionApplication byOfferToken(String token) {
        if (token == null || token.length() > 200) throw ApiException.notFound("Offer");
        return applications.findByOfferTokenHash(hash(token)).orElseThrow(() -> ApiException.notFound("Offer"));
    }

    private void ensureOfferValid(AdmissionApplication a) {
        if (a.getOfferExpiresAt() != null && Instant.now().isAfter(a.getOfferExpiresAt())) {
            throw ApiException.rule("offer_expired", "The offer has expired");
        }
    }

    private AdmissionApplication newApplication(ApplicationRequest req, String source) {
        AdmissionApplication a = new AdmissionApplication();
        AcademicYear year = req.academicYearId() != null
                ? years.findById(req.academicYearId()).orElseThrow(() -> ApiException.notFound("Academic year"))
                : years.findByCurrentTrue().orElseThrow(() -> ApiException.rule("no_current_year", "No current academic year configured"));
        a.setApplicationNo(sequences.format("APP-" + year.getStartDate().getYear(), 5, sequences.next("application_no." + year.getId())));
        a.setAcademicYearId(year.getId());
        a.setSource(source);
        apply(a, req);
        return a;
    }

    private void apply(AdmissionApplication a, ApplicationRequest req) {
        Program p = org.program(req.programId());
        if (!p.isActive()) throw ApiException.rule("program_closed", "Program is not accepting applications");
        a.setApplicantName(req.applicantName().trim());
        a.setEmail(User.normalizeEmail(req.email()));
        a.setPhone(req.phone().trim());
        a.setDateOfBirth(req.dateOfBirth());
        a.setGender(req.gender());
        a.setAddress(req.address());
        a.setCategory(req.category());
        a.setProgramId(p.getId());
        a.setPreviousInstitution(req.previousInstitution());
        a.setPreviousScore(req.previousScore());
        a.setGuardianName(req.guardianName().trim());
        a.setGuardianRelation(req.guardianRelation().trim());
        a.setGuardianPhone(req.guardianPhone().trim());
        a.setGuardianEmail(req.guardianEmail() == null || req.guardianEmail().isBlank() ? null : User.normalizeEmail(req.guardianEmail()));
    }

    /** The newest active batch of the program starting in the application's academic year (or the given batch). */
    private Batch resolveTargetBatch(AdmissionApplication a, UUID requested) {
        if (requested != null) {
            Batch b = org.batch(requested);
            if (!b.getProgramId().equals(a.getProgramId())) throw ApiException.badRequest("batch_mismatch", "Batch belongs to another program");
            return b;
        }
        int startYear = years.findById(a.getAcademicYearId()).orElseThrow().getStartDate().getYear();
        return org.batches(a.getProgramId()).stream().filter(b -> b.startYear() == startYear && "ACTIVE".equals(b.status()))
                .findFirst().map(b -> org.batch(b.id()))
                .orElseThrow(() -> ApiException.rule("no_batch", "Create the " + startYear + " batch for this program first"));
    }

    /** Requested section, or the section with the most free seats; capacity is enforced under a row lock. */
    private Section chooseSection(Batch batch, UUID requested) {
        List<Section> candidates = new ArrayList<>(requested != null ? List.of(org.section(requested))
                : org.sections(batch.getId()).stream().map(v -> org.section(v.id())).toList());
        if (candidates.isEmpty()) throw ApiException.rule("no_section", "The batch has no sections");
        candidates.sort(Comparator.comparing(Section::getId));
        for (Section s : candidates) jdbc.query("select id from sections where id = ? for update", rs -> {
        }, s.getId());
        return candidates.stream()
                .map(s -> Map.entry(s, s.getCapacity() - students.countBySectionIdAndStatus(s.getId(), "ACTIVE")))
                .filter(e -> e.getValue() > 0)
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElseThrow(() -> ApiException.rule("sections_full", "All sections of the batch are at capacity"));
    }

    private void require(AdmissionApplication a, String action) {
        if (!ACTIONS.getOrDefault(a.getStatus(), Set.of()).contains(action)) {
            throw ApiException.rule("invalid_state", "Cannot " + action.toLowerCase().replace('_', ' ') + " an application that is " + a.getStatus().toLowerCase());
        }
    }

    private AdmissionApplication get(UUID id) {
        return applications.findById(id).orElseThrow(() -> ApiException.notFound("Application"));
    }

    private AdmissionApplication lock(UUID id) {
        return applications.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Application"));
    }

    private void event(AdmissionApplication a, String from, String to, String note) {
        AdmissionEvent e = new AdmissionEvent();
        e.setApplicationId(a.getId());
        e.setFromStatus(from);
        e.setToStatus(to);
        e.setActorId(currentUser.findId().orElse(null));
        e.setNote(note);
        events.save(e);
    }

    private static ApplicationSummary summary(AdmissionApplication a, String programCode) {
        return new ApplicationSummary(a.getId(), a.getApplicationNo(), a.getApplicantName(), a.getEmail(), a.getPhone(), a.getProgramId(),
                programCode, a.getStatus(), a.getSource(), a.isDocumentsVerified(), a.getSubmittedAt(), a.getCreatedAt(), a.getVersion());
    }

    private static ApplicationRequest form(AdmissionApplication a) {
        return new ApplicationRequest(a.getApplicantName(), a.getEmail(), a.getPhone(), a.getDateOfBirth(), a.getGender(), a.getAddress(),
                a.getCategory(), a.getProgramId(), a.getAcademicYearId(), a.getPreviousInstitution(), a.getPreviousScore(),
                a.getGuardianName(), a.getGuardianRelation(), a.getGuardianPhone(), a.getGuardianEmail(), a.getVersion());
    }

    private static String newToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("offer:" + token).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
