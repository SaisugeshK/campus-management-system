package com.college.placements;

import com.college.exams.AcademicRecord;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Placements and internships: companies, drives with eligibility rules (programs, graduating year, minimum CGPA,
 * maximum open backlogs), applications with an eligibility snapshot, shortlisting and selection, offers. A student
 * holds at most one accepted full-time offer (database constraint); accepting one withdraws their other open
 * placement applications. Internships are not limited.
 */
@Service
@Transactional
public class PlacementService {

    private static final Set<String> APP_STATUSES = Set.of("SHORTLISTED", "REJECTED", "SELECTED");

    public record CompanyInput(@NotBlank @Size(max = 200) String name, @Size(max = 100) String sector, @Size(max = 300) String website,
                               @Size(max = 200) String contactName, @Email @Size(max = 254) String contactEmail,
                               @Size(max = 32) String contactPhone, @Size(max = 2000) String notes) {
    }

    public record Company(UUID id, String name, String sector, String website, String contactName, String contactEmail,
                          String contactPhone, String notes, int drives, int offers) {
    }

    public record DriveInput(@NotNull UUID companyId, @NotBlank @Pattern(regexp = "PLACEMENT|INTERNSHIP") String kind,
                             @NotBlank @Size(max = 300) String title, @NotBlank @Size(max = 200) String roleTitle,
                             @Size(max = 8000) String description, @Size(max = 200) String location,
                             @DecimalMin("0") BigDecimal packageAmount, @DecimalMin("0") @DecimalMax("10") BigDecimal minCgpa,
                             @Min(0) Integer maxBacklogs, Integer graduatingYear, @NotNull Instant applicationDeadline,
                             LocalDate driveDate, List<UUID> programIds, Long version) {
    }

    public record DriveStatusInput(@NotBlank @Pattern(regexp = "OPEN|CLOSED|COMPLETED|CANCELLED") String status) {
    }

    public record Eligibility(boolean eligible, List<String> reasons, BigDecimal cgpa, int backlogs) {
    }

    public record Drive(UUID id, UUID companyId, String companyName, String kind, String title, String roleTitle, String description,
                        String location, BigDecimal packageAmount, String currency, BigDecimal minCgpa, Integer maxBacklogs,
                        Integer graduatingYear, Instant applicationDeadline, LocalDate driveDate, String status, List<UUID> programIds,
                        List<String> programNames, int applicants, int selected, long version,
                        String myApplicationStatus, UUID myApplicationId, Eligibility myEligibility) {
    }

    public record ApplicationStatusInput(@NotBlank String status, @Size(max = 1000) String note) {
    }

    public record OfferInput(@DecimalMin("0") BigDecimal packageAmount, LocalDate joiningDate, LocalDate endDate) {
    }

    public record RespondInput(@NotNull Boolean accept) {
    }

    public record Offer(UUID id, String kind, BigDecimal packageAmount, String currency, LocalDate joiningDate, LocalDate endDate,
                        String status, Instant respondedAt) {
    }

    public record Application(UUID id, UUID driveId, String driveTitle, String companyName, String kind, UUID studentId, String rollNo,
                              String studentName, String program, String status, BigDecimal cgpaAtApply, int backlogsAtApply,
                              String roundNote, Instant appliedAt, Offer offer) {
    }

    public record Stats(int students, int placed, int internships, BigDecimal highestPackage, BigDecimal averagePackage,
                        List<Map<String, Object>> byProgram) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AcademicRecord record;
    private final AuditService audit;
    private final NotificationService notifications;

    public PlacementService(JdbcTemplate jdbc, CurrentUser currentUser, AcademicRecord record, AuditService audit, NotificationService notifications) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.record = record;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ================================================================== companies

    @Transactional(readOnly = true)
    public List<Company> companies() {
        currentUser.require("placements.manage");
        return jdbc.query("""
                select c.*, (select count(*) from placement_drives d where d.company_id = c.id) drives,
                  (select count(*) from job_offers o join job_applications a on a.id = o.application_id join placement_drives d on d.id = a.drive_id
                   where d.company_id = c.id and o.status = 'ACCEPTED') offers
                from companies c order by c.name
                """, (rs, i) -> new Company(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("sector"), rs.getString("website"),
                rs.getString("contact_name"), rs.getString("contact_email"), rs.getString("contact_phone"), rs.getString("notes"),
                rs.getInt("drives"), rs.getInt("offers")));
    }

    public Company saveCompany(UUID id, CompanyInput in) {
        currentUser.require("placements.manage");
        try {
            if (id == null) {
                id = UUID.randomUUID();
                jdbc.update("""
                        insert into companies (id, name, sector, website, contact_name, contact_email, contact_phone, notes, created_at, updated_at)
                        values (?,?,?,?,?,?,?,?, now(), now())
                        """, id, in.name().trim(), blank(in.sector()), blank(in.website()), blank(in.contactName()), blank(in.contactEmail()),
                        blank(in.contactPhone()), blank(in.notes()));
            } else if (jdbc.update("""
                    update companies set name = ?, sector = ?, website = ?, contact_name = ?, contact_email = ?, contact_phone = ?, notes = ?, updated_at = now()
                    where id = ?
                    """, in.name().trim(), blank(in.sector()), blank(in.website()), blank(in.contactName()), blank(in.contactEmail()),
                    blank(in.contactPhone()), blank(in.notes()), id) == 0) {
                throw ApiException.notFound("Company");
            }
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_company", "A company with this name already exists");
        }
        audit.record("placement.company_save", "Company", id, in.name());
        UUID found = id;
        return companies().stream().filter(c -> c.id().equals(found)).findFirst().orElseThrow();
    }

    // ================================================================== drives

    /** Officers see every drive; students see open (and their own past) drives with their eligibility. */
    @Transactional(readOnly = true)
    public List<Drive> drives(String status) {
        AuthContext ctx = currentUser.get();
        boolean officer = ctx.has("placements.manage");
        UUID student = officer ? null : myStudentId(ctx);
        if (!officer && student == null) throw ApiException.forbidden("Placements are for students and placement staff");
        List<UUID> ids = jdbc.queryForList("""
                select d.id from placement_drives d where (cast(? as varchar) is null or d.status = ?)
                  and (? or d.status in ('OPEN','CLOSED','COMPLETED') and (d.status = 'OPEN'
                       or exists (select 1 from job_applications a where a.drive_id = d.id and a.student_id = ?)))
                order by d.application_deadline desc limit 300
                """, UUID.class, status, status, officer, student);
        return ids.stream().map(id -> drive(id, student)).toList();
    }

    @Transactional(readOnly = true)
    public Drive driveDetail(UUID id) {
        AuthContext ctx = currentUser.get();
        boolean officer = ctx.has("placements.manage");
        UUID student = officer ? null : myStudentId(ctx);
        Drive d = drive(id, student);
        if (!officer && (student == null || "DRAFT".equals(d.status()) || "CANCELLED".equals(d.status()) && d.myApplicationId() == null)) {
            throw ApiException.notFound("Drive");
        }
        return d;
    }

    public Drive saveDrive(UUID id, DriveInput in) {
        AuthContext ctx = currentUser.require("placements.manage");
        if (in.driveDate() != null && in.applicationDeadline().isAfter(in.driveDate().plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant())) {
            throw ApiException.badRequest("invalid_dates", "Applications must close before the drive date");
        }
        if (id == null) {
            id = UUID.randomUUID();
            jdbc.update("""
                    insert into placement_drives (id, company_id, kind, title, role_title, description, location, package_amount, min_cgpa, max_backlogs,
                      graduating_year, application_deadline, drive_date, created_by, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, in.companyId(), in.kind(), in.title().trim(), in.roleTitle().trim(), blank(in.description()), blank(in.location()),
                    in.packageAmount(), in.minCgpa(), in.maxBacklogs(), in.graduatingYear(), Timestamp.from(in.applicationDeadline()), in.driveDate(), ctx.userId());
        } else {
            Map<String, Object> d = lockDrive(id);
            if (!Set.of("DRAFT", "OPEN").contains((String) d.get("status"))) throw ApiException.rule("not_editable", "Closed drives cannot be edited");
            if (in.version() == null || in.version() != ((Number) d.get("version")).longValue()) throw ApiException.conflict("stale", "The drive was changed by someone else. Reload and try again.");
            jdbc.update("""
                    update placement_drives set company_id = ?, kind = ?, title = ?, role_title = ?, description = ?, location = ?, package_amount = ?,
                      min_cgpa = ?, max_backlogs = ?, graduating_year = ?, application_deadline = ?, drive_date = ?, updated_at = now(), version = version + 1
                    where id = ?
                    """, in.companyId(), in.kind(), in.title().trim(), in.roleTitle().trim(), blank(in.description()), blank(in.location()),
                    in.packageAmount(), in.minCgpa(), in.maxBacklogs(), in.graduatingYear(), Timestamp.from(in.applicationDeadline()), in.driveDate(), id);
            jdbc.update("delete from placement_drive_programs where drive_id = ?", id);
        }
        if (in.programIds() != null) {
            for (UUID p : in.programIds()) jdbc.update("insert into placement_drive_programs (drive_id, program_id) values (?,?) on conflict do nothing", id, p);
        }
        audit.record("placement.drive_save", "PlacementDrive", id, in.title());
        return drive(id, null);
    }

    /** DRAFT → OPEN (announced to eligible students) → CLOSED → COMPLETED; or CANCELLED. */
    public Drive setDriveStatus(UUID id, DriveStatusInput in) {
        currentUser.require("placements.manage");
        Map<String, Object> d = lockDrive(id);
        String from = (String) d.get("status");
        boolean ok = switch (in.status()) {
            case "OPEN" -> "DRAFT".equals(from) || "CLOSED".equals(from);
            case "CLOSED" -> "OPEN".equals(from);
            case "COMPLETED" -> "CLOSED".equals(from);
            case "CANCELLED" -> !Set.of("COMPLETED", "CANCELLED").contains(from);
            default -> false;
        };
        if (!ok) throw ApiException.rule("invalid_transition", "A " + from.toLowerCase() + " drive cannot become " + in.status().toLowerCase());
        if ("OPEN".equals(in.status()) && inst(d.get("application_deadline")).isBefore(Instant.now())) {
            throw ApiException.rule("deadline_passed", "Move the application deadline into the future before opening the drive");
        }
        jdbc.update("update placement_drives set status = ?, updated_at = now(), version = version + 1 where id = ?", in.status(), id);
        audit.record("placement.drive_status", "PlacementDrive", id, in.status());
        if ("OPEN".equals(in.status()) && "DRAFT".equals(from)) announce(id);
        if ("CANCELLED".equals(in.status())) {
            List<UUID> users = jdbc.queryForList("""
                    select s.user_id from job_applications a join students s on s.id = a.student_id where a.drive_id = ? and s.user_id is not null
                    """, UUID.class, id);
            notifications.notifyAll(users, "placement", "Drive cancelled: " + d.get("title"), null, "/placements/drives/" + id);
        }
        return drive(id, null);
    }

    private void announce(UUID driveId) {
        Map<String, Object> d = jdbc.queryForMap("select title, kind from placement_drives where id = ?", driveId);
        List<UUID> candidates = jdbc.queryForList("""
                select s.id from students s join batches b on b.id = s.batch_id where s.status = 'ACTIVE' and s.user_id is not null
                  and (not exists (select 1 from placement_drive_programs dp where dp.drive_id = ?)
                       or s.program_id in (select program_id from placement_drive_programs where drive_id = ?))
                  and ((select graduating_year from placement_drives where id = ?) is null or b.end_year = (select graduating_year from placement_drives where id = ?))
                """, UUID.class, driveId, driveId, driveId, driveId);
        for (UUID s : candidates) {
            if (!eligibility(driveId, s).eligible()) continue;
            jdbc.queryForList("select user_id from students where id = ?", UUID.class, s).forEach(u ->
                    notifications.notify(u, "placement", ("INTERNSHIP".equals(d.get("kind")) ? "New internship: " : "New placement drive: ") + d.get("title"),
                            "You are eligible to apply", "/placements/drives/" + driveId, "drive:" + driveId));
        }
    }

    // ================================================================== eligibility and applications

    Eligibility eligibility(UUID driveId, UUID studentId) {
        Map<String, Object> d = jdbc.queryForMap("select * from placement_drives where id = ?", driveId);
        Map<String, Object> s = jdbc.queryForMap("""
                select s.status, s.program_id, b.end_year from students s join batches b on b.id = s.batch_id where s.id = ?
                """, studentId);
        AcademicRecord.Standing st = record.standing(studentId);
        List<String> reasons = new ArrayList<>();
        if (!"ACTIVE".equals(s.get("status"))) reasons.add("Your student record is not active");
        List<UUID> programs = jdbc.queryForList("select program_id from placement_drive_programs where drive_id = ?", UUID.class, driveId);
        if (!programs.isEmpty() && !programs.contains((UUID) s.get("program_id"))) reasons.add("Your program is not eligible for this drive");
        Integer year = (Integer) d.get("graduating_year");
        if (year != null && !year.equals(s.get("end_year"))) reasons.add("Open to students graduating in " + year);
        BigDecimal min = (BigDecimal) d.get("min_cgpa");
        if (min != null && (st.cgpa() == null || st.cgpa().compareTo(min) < 0)) {
            reasons.add("Needs a CGPA of at least " + min + (st.cgpa() == null ? " (you have no graded results yet)" : " (yours is " + st.cgpa() + ")"));
        }
        Integer maxBacklogs = (Integer) d.get("max_backlogs");
        if (maxBacklogs != null && st.backlogs() > maxBacklogs) reasons.add("At most " + maxBacklogs + " open backlog(s) allowed (you have " + st.backlogs() + ")");
        if ("PLACEMENT".equals(d.get("kind"))) {
            Integer accepted = jdbc.queryForObject("select count(*) from job_offers where student_id = ? and kind = 'PLACEMENT' and status = 'ACCEPTED'",
                    Integer.class, studentId);
            if (accepted != null && accepted > 0) reasons.add("You have already accepted a placement offer");
        }
        return new Eligibility(reasons.isEmpty(), reasons, st.cgpa(), st.backlogs());
    }

    public Application apply(UUID driveId) {
        AuthContext ctx = currentUser.require("placements.apply");
        UUID student = myStudentId(ctx);
        if (student == null) throw ApiException.forbidden("Only students can apply");
        Map<String, Object> d = lockDrive(driveId);
        if (!"OPEN".equals(d.get("status"))) throw ApiException.rule("not_open", "This drive is not taking applications");
        if (inst(d.get("application_deadline")).isBefore(Instant.now())) throw ApiException.rule("deadline_passed", "The application deadline has passed");
        Eligibility e = eligibility(driveId, student);
        if (!e.eligible()) throw ApiException.rule("not_eligible", String.join("; ", e.reasons()));
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into job_applications (id, drive_id, student_id, cgpa_at_apply, backlogs_at_apply, applied_at, updated_at) values (?,?,?,?,?, now(), now())
                    """, id, driveId, student, e.cgpa(), e.backlogs());
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("already_applied", "You have already applied to this drive");
        }
        audit.record("placement.apply", "JobApplication", id, String.valueOf(d.get("title")));
        return application(id);
    }

    public Application withdraw(UUID applicationId) {
        AuthContext ctx = currentUser.get();
        Application a = application(applicationId);
        if (!a.studentId().equals(myStudentId(ctx))) throw ApiException.notFound("Application");
        if (!Set.of("APPLIED", "SHORTLISTED").contains(a.status())) throw ApiException.rule("cannot_withdraw", "This application can no longer be withdrawn");
        jdbc.update("update job_applications set status = 'WITHDRAWN', updated_at = now(), version = version + 1 where id = ?", applicationId);
        audit.record("placement.withdraw", "JobApplication", applicationId, null);
        return application(applicationId);
    }

    @Transactional(readOnly = true)
    public List<Application> driveApplications(UUID driveId) {
        currentUser.require("placements.manage");
        return jdbc.queryForList("""
                select a.id from job_applications a join students s on s.id = a.student_id where a.drive_id = ? order by s.roll_no
                """, UUID.class, driveId).stream().map(this::application).toList();
    }

    @Transactional(readOnly = true)
    public List<Application> myApplications() {
        AuthContext ctx = currentUser.get();
        UUID student = myStudentId(ctx);
        if (student == null) return List.of();
        return jdbc.queryForList("select id from job_applications where student_id = ? order by applied_at desc", UUID.class, student)
                .stream().map(this::application).toList();
    }

    /** Shortlist, reject or select an applicant; each change is audited and the student is told. */
    public Application updateApplication(UUID applicationId, ApplicationStatusInput in) {
        currentUser.require("placements.manage");
        if (!APP_STATUSES.contains(in.status())) throw ApiException.badRequest("invalid_status", "Use SHORTLISTED, REJECTED or SELECTED");
        Map<String, Object> a = jdbc.queryForList("select * from job_applications where id = ? for update", applicationId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Application"));
        String from = (String) a.get("status");
        if (Set.of("WITHDRAWN", "REJECTED", "SELECTED").contains(from)) throw ApiException.rule("final_state", "The application is already " + from.toLowerCase());
        jdbc.update("update job_applications set status = ?, round_note = ?, updated_at = now(), version = version + 1 where id = ?",
                in.status(), blank(in.note()), applicationId);
        audit.record("placement.application_status", "JobApplication", applicationId, in.status());
        Application view = application(applicationId);
        notifyStudent(view.studentId(), view.companyName() + ": " + humanStatus(in.status()), in.note(), "/placements/applications");
        return view;
    }

    public Application makeOffer(UUID applicationId, OfferInput in) {
        AuthContext ctx = currentUser.require("placements.manage");
        Application a = application(applicationId);
        if (!"SELECTED".equals(a.status())) throw ApiException.rule("not_selected", "Select the applicant before making an offer");
        if (in.joiningDate() != null && in.endDate() != null && in.endDate().isBefore(in.joiningDate())) throw ApiException.badRequest("invalid_dates", "The end date is before the start date");
        BigDecimal pkg = in.packageAmount() != null ? in.packageAmount()
                : jdbc.queryForObject("select package_amount from placement_drives where id = ?", BigDecimal.class, a.driveId());
        try {
            jdbc.update("""
                    insert into job_offers (id, application_id, student_id, kind, package_amount, joining_date, end_date, created_by, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?, now(), now())
                    """, UUID.randomUUID(), applicationId, a.studentId(), a.kind(), pkg, in.joiningDate(), in.endDate(), ctx.userId());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("offer_exists", "An offer was already made for this application");
        }
        audit.record("placement.offer", "JobApplication", applicationId, String.valueOf(pkg));
        notifyStudent(a.studentId(), "Offer from " + a.companyName(), "Please accept or decline", "/placements/applications");
        return application(applicationId);
    }

    /** Accepting a full-time offer withdraws the student's other open placement applications. */
    public Application respond(UUID offerId, RespondInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> o = jdbc.queryForList("select * from job_offers where id = ? for update", offerId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Offer"));
        UUID student = (UUID) o.get("student_id");
        if (!student.equals(myStudentId(ctx))) throw ApiException.notFound("Offer");
        if (!"OFFERED".equals(o.get("status"))) throw ApiException.conflict("already_answered", "You have already answered this offer");
        jdbc.query("select id from students where id = ? for update", rs -> {
        }, student);
        try {
            jdbc.update("update job_offers set status = ?, responded_at = now(), updated_at = now() where id = ?", in.accept() ? "ACCEPTED" : "DECLINED", offerId);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_placed", "You have already accepted another placement offer");
        }
        if (in.accept() && "PLACEMENT".equals(o.get("kind"))) {
            int n = jdbc.update("""
                    update job_applications a set status = 'WITHDRAWN', round_note = 'Withdrawn automatically: another offer accepted', updated_at = now(), version = a.version + 1
                    from placement_drives d where d.id = a.drive_id and d.kind = 'PLACEMENT' and a.student_id = ? and a.status in ('APPLIED','SHORTLISTED')
                    """, student);
            jdbc.update("""
                    update job_offers set status = 'DECLINED', responded_at = now(), updated_at = now()
                    where student_id = ? and kind = 'PLACEMENT' and status = 'OFFERED' and id <> ?
                    """, student, offerId);
            if (n > 0) audit.record("placement.auto_withdraw", "Student", student, n + " application(s)");
        }
        audit.record("placement.offer_response", "JobOffer", offerId, in.accept() ? "ACCEPTED" : "DECLINED");
        return application((UUID) o.get("application_id"));
    }

    @Transactional(readOnly = true)
    public Stats stats(Integer graduatingYear) {
        currentUser.require("placements.manage");
        Map<String, Object> t = jdbc.queryForMap("""
                select (select count(*) from students s join batches b on b.id = s.batch_id where s.status in ('ACTIVE','GRADUATED')
                          and (cast(? as int) is null or b.end_year = ?)) students,
                  count(distinct o.student_id) filter (where o.kind = 'PLACEMENT') placed,
                  count(distinct o.student_id) filter (where o.kind = 'INTERNSHIP') interns,
                  max(o.package_amount) filter (where o.kind = 'PLACEMENT') highest,
                  round(avg(o.package_amount) filter (where o.kind = 'PLACEMENT'), 2) average
                from job_offers o join students s on s.id = o.student_id join batches b on b.id = s.batch_id
                where o.status = 'ACCEPTED' and (cast(? as int) is null or b.end_year = ?)
                """, graduatingYear, graduatingYear, graduatingYear, graduatingYear);
        List<Map<String, Object>> byProgram = jdbc.queryForList("""
                select p.name program, count(distinct s.id) students,
                  count(distinct o.student_id) filter (where o.kind = 'PLACEMENT' and o.status = 'ACCEPTED') placed
                from students s join programs p on p.id = s.program_id join batches b on b.id = s.batch_id
                left join job_offers o on o.student_id = s.id
                where s.status in ('ACTIVE','GRADUATED') and (cast(? as int) is null or b.end_year = ?)
                group by p.name order by p.name
                """, graduatingYear, graduatingYear);
        return new Stats(((Number) t.get("students")).intValue(), ((Number) t.get("placed")).intValue(), ((Number) t.get("interns")).intValue(),
                (BigDecimal) t.get("highest"), (BigDecimal) t.get("average"), byProgram);
    }

    // ================================================================== helpers

    private Drive drive(UUID id, UUID student) {
        Map<String, Object> d = jdbc.queryForList("""
                select d.*, c.name company_name,
                  (select count(*) from job_applications a where a.drive_id = d.id and a.status <> 'WITHDRAWN') applicants,
                  (select count(*) from job_applications a where a.drive_id = d.id and a.status = 'SELECTED') selected
                from placement_drives d join companies c on c.id = d.company_id where d.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Drive"));
        List<UUID> programIds = jdbc.queryForList("select program_id from placement_drive_programs where drive_id = ?", UUID.class, id);
        List<String> programNames = jdbc.queryForList("""
                select p.name from placement_drive_programs dp join programs p on p.id = dp.program_id where dp.drive_id = ? order by p.name
                """, String.class, id);
        String myStatus = null;
        UUID myApp = null;
        Eligibility elig = null;
        if (student != null) {
            List<Map<String, Object>> mine = jdbc.queryForList("select id, status from job_applications where drive_id = ? and student_id = ?", id, student);
            if (!mine.isEmpty()) {
                myApp = (UUID) mine.get(0).get("id");
                myStatus = (String) mine.get(0).get("status");
            }
            elig = eligibility(id, student);
        }
        return new Drive(id, (UUID) d.get("company_id"), (String) d.get("company_name"), (String) d.get("kind"), (String) d.get("title"),
                (String) d.get("role_title"), (String) d.get("description"), (String) d.get("location"), (BigDecimal) d.get("package_amount"),
                (String) d.get("currency"), (BigDecimal) d.get("min_cgpa"), (Integer) d.get("max_backlogs"), (Integer) d.get("graduating_year"),
                inst(d.get("application_deadline")), day(d.get("drive_date")),
                (String) d.get("status"), programIds, programNames, ((Number) d.get("applicants")).intValue(), ((Number) d.get("selected")).intValue(),
                ((Number) d.get("version")).longValue(), myStatus, myApp, elig);
    }

    private Application application(UUID id) {
        Map<String, Object> a = jdbc.queryForList("""
                select a.*, d.title drive_title, d.kind, c.name company_name, s.roll_no, s.full_name, p.name program from job_applications a
                join placement_drives d on d.id = a.drive_id join companies c on c.id = d.company_id
                join students s on s.id = a.student_id join programs p on p.id = s.program_id where a.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Application"));
        Offer offer = jdbc.query("select * from job_offers where application_id = ?", (rs, i) -> new Offer(rs.getObject("id", UUID.class),
                rs.getString("kind"), rs.getBigDecimal("package_amount"), rs.getString("currency"), rs.getObject("joining_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getString("status"),
                rs.getTimestamp("responded_at") == null ? null : rs.getTimestamp("responded_at").toInstant()), id).stream().findFirst().orElse(null);
        return new Application(id, (UUID) a.get("drive_id"), (String) a.get("drive_title"), (String) a.get("company_name"), (String) a.get("kind"),
                (UUID) a.get("student_id"), (String) a.get("roll_no"), (String) a.get("full_name"), (String) a.get("program"), (String) a.get("status"),
                (BigDecimal) a.get("cgpa_at_apply"), ((Number) a.get("backlogs_at_apply")).intValue(), (String) a.get("round_note"),
                inst(a.get("applied_at")), offer);
    }

    private Map<String, Object> lockDrive(UUID id) {
        return jdbc.queryForList("select * from placement_drives where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Drive"));
    }

    private UUID myStudentId(AuthContext ctx) {
        return jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
    }

    private void notifyStudent(UUID studentId, String title, String body, String link) {
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId)
                .forEach(u -> notifications.notify(u, "placement", title, body, link));
    }

    private static String humanStatus(String s) {
        return switch (s) {
            case "SHORTLISTED" -> "you are shortlisted";
            case "SELECTED" -> "you are selected";
            default -> "application not taken forward";
        };
    }

    private static Instant inst(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        return (Instant) o;
    }

    private static LocalDate day(Object o) {
        return o == null ? null : o instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) o;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
