package com.college.alumni;

import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Alumni (PLAN.md section 5): profiles linked to graduated students, a directory that shows only people who agreed to
 * be listed (contact details only with separate consent), alumni events with RSVPs, and mentoring requests from
 * current students to alumni who offer mentoring. Consent can be withdrawn at any time.
 */
@Service
@Transactional
public class AlumniService {

    public record ProfileInput(@Size(max = 200) String currentOrg, @Size(max = 200) String jobTitle, @Size(max = 100) String city,
                               @Size(max = 300) @Pattern(regexp = "^$|https?://.+") String linkedinUrl, boolean consentDirectory,
                               boolean consentContact, boolean mentorAvailable) {
    }

    public record ManualProfileInput(@NotBlank @Size(max = 200) String fullName, @NotBlank @Email @Size(max = 254) String email,
                                     @NotNull @Min(1950) @Max(2100) Integer graduationYear, UUID programId) {
    }

    public record Profile(UUID id, UUID userId, String fullName, String email, String phoneOrNull, int graduationYear, String program,
                          String currentOrg, String jobTitle, String city, String linkedinUrl, boolean consentDirectory, boolean consentContact,
                          boolean mentorAvailable, boolean mine) {
    }

    public record EventInput(@NotBlank @Size(max = 300) String title, @Size(max = 4000) String description, @Size(max = 200) String venue,
                             @NotNull Instant startsAt) {
    }

    public record Event(UUID id, String title, String description, String venue, Instant startsAt, int going, String myRsvp) {
    }

    public record RsvpInput(@NotBlank @Pattern(regexp = "GOING|NOT_GOING") String status) {
    }

    public record MentoringInput(@NotNull UUID profileId, @NotBlank @Size(max = 2000) String message) {
    }

    public record MentoringDecision(boolean accept) {
    }

    public record MentoringRequest(UUID id, UUID profileId, String alumnusName, String studentName, String contactEmail, String message, String status,
                                   Instant createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;

    public AlumniService(JdbcTemplate jdbc, CurrentUser currentUser, AuditService audit, NotificationService notifications) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ================================================================== profiles

    /** True when the signed-in user has an alumni profile or a graduated student record. */
    public boolean isAlumnus() {
        Boolean yes = jdbc.queryForObject("""
                select exists (select 1 from alumni_profiles where user_id = ?)
                    or exists (select 1 from students where user_id = ? and status = 'GRADUATED')
                """, Boolean.class, currentUser.get().userId(), currentUser.get().userId());
        return Boolean.TRUE.equals(yes);
    }

    /** The signed-in graduate's profile; created from their student record on first visit. */
    public Profile mine() {
        AuthContext ctx = currentUser.get();
        UUID id = jdbc.queryForList("select id from alumni_profiles where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
        if (id == null) {
            Map<String, Object> s = jdbc.queryForList("""
                    select s.id, s.full_name, s.email, s.program_id, coalesce(extract(year from s.graduated_on)::int, b.end_year) grad_year
                    from students s join batches b on b.id = s.batch_id where s.user_id = ? and s.status = 'GRADUATED'
                    """, ctx.userId()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Alumni profile"));
            id = UUID.randomUUID();
            try {
                jdbc.update("""
                        insert into alumni_profiles (id, student_id, user_id, full_name, email, graduation_year, program_id, created_at, updated_at)
                        values (?,?,?,?,?,?,?, now(), now())
                        """, id, s.get("id"), ctx.userId(), s.get("full_name"), s.get("email"), s.get("grad_year"), s.get("program_id"));
            } catch (DuplicateKeyException e) {
                id = jdbc.queryForObject("select id from alumni_profiles where student_id = ?", UUID.class, s.get("id"));
                jdbc.update("update alumni_profiles set user_id = ? where id = ? and user_id is null", ctx.userId(), id);
            }
        }
        return profile(ctx, id);
    }

    public Profile updateMine(ProfileInput in) {
        AuthContext ctx = currentUser.get();
        Profile p = mine();
        jdbc.update("""
                update alumni_profiles set current_org = ?, job_title = ?, city = ?, linkedin_url = ?, consent_directory = ?, consent_contact = ?,
                  mentor_available = ?, updated_at = now() where id = ?
                """, blank(in.currentOrg()), blank(in.jobTitle()), blank(in.city()), blank(in.linkedinUrl()), in.consentDirectory(),
                in.consentDirectory() && in.consentContact(), in.consentDirectory() && in.mentorAvailable(), p.id());
        audit.record("alumni.profile_update", "AlumniProfile", p.id(), "directory=" + in.consentDirectory() + " contact=" + in.consentContact());
        return profile(ctx, p.id());
    }

    /** Alumni office adds alumni who graduated before the system (no student record). */
    public Profile addManual(ManualProfileInput in) {
        AuthContext ctx = currentUser.require("alumni.manage");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into alumni_profiles (id, full_name, email, graduation_year, program_id, created_at, updated_at) values (?,?,?,?,?, now(), now())
                """, id, in.fullName().trim(), in.email().trim().toLowerCase(), in.graduationYear(), in.programId());
        audit.record("alumni.add", "AlumniProfile", id, in.fullName());
        return profile(ctx, id);
    }

    /**
     * Directory: everyone signed in sees only listed (consenting) alumni; email only with contact consent. The alumni
     * office sees every profile, with consent flags, but contact details still only with consent.
     */
    @Transactional(readOnly = true)
    public List<Profile> directory(String q, Integer year, boolean mentorsOnly) {
        AuthContext ctx = currentUser.get();
        boolean office = ctx.has("alumni.manage");
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase() + "%";
        return jdbc.queryForList("""
                select a.id from alumni_profiles a where (? or a.consent_directory) and (not ? or a.mentor_available)
                  and (cast(? as int) is null or a.graduation_year = ?)
                  and (cast(? as varchar) is null or lower(a.full_name) like ? or lower(coalesce(a.current_org,'')) like ? or lower(coalesce(a.city,'')) like ?)
                order by a.graduation_year desc, a.full_name limit 500
                """, UUID.class, office, mentorsOnly, year, year, like, like, like, like).stream().map(id -> profile(ctx, id)).toList();
    }

    // ================================================================== events

    @Transactional(readOnly = true)
    public List<Event> events() {
        AuthContext ctx = currentUser.get();
        UUID me = myProfileId(ctx);
        return jdbc.query("""
                select e.*, (select count(*) from alumni_event_rsvps r where r.event_id = e.id and r.status = 'GOING') going,
                  (select r.status from alumni_event_rsvps r where r.event_id = e.id and r.profile_id = ?) mine
                from alumni_events e where e.starts_at > now() - interval '30 days' order by e.starts_at
                """, (rs, i) -> new Event(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("description"), rs.getString("venue"),
                rs.getTimestamp("starts_at").toInstant(), rs.getInt("going"), rs.getString("mine")), me);
    }

    public Event createEvent(EventInput in) {
        AuthContext ctx = currentUser.require("alumni.manage");
        UUID id = UUID.randomUUID();
        jdbc.update("insert into alumni_events (id, title, description, venue, starts_at, created_by, created_at) values (?,?,?,?,?,?, now())",
                id, in.title().trim(), blank(in.description()), blank(in.venue()), Timestamp.from(in.startsAt()), ctx.userId());
        List<UUID> users = jdbc.queryForList("select user_id from alumni_profiles where user_id is not null and consent_directory", UUID.class);
        notifications.notifyAll(users, "alumni", "Alumni event: " + in.title(), null, "/alumni");
        audit.record("alumni.event", "AlumniEvent", id, in.title());
        return events().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    public Event rsvp(UUID eventId, RsvpInput in) {
        AuthContext ctx = currentUser.get();
        UUID me = myProfileId(ctx);
        if (me == null) throw ApiException.forbidden("Only alumni can respond");
        jdbc.update("""
                insert into alumni_event_rsvps (event_id, profile_id, status, updated_at) values (?,?,?, now())
                on conflict (event_id, profile_id) do update set status = excluded.status, updated_at = now()
                """, eventId, me, in.status());
        return events().stream().filter(e -> e.id().equals(eventId)).findFirst().orElseThrow(() -> ApiException.notFound("Event"));
    }

    // ================================================================== mentoring

    public MentoringRequest requestMentoring(MentoringInput in) {
        AuthContext ctx = currentUser.get();
        UUID student = jdbc.queryForList("select id from students where user_id = ? and status = 'ACTIVE'", UUID.class, ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("Only current students can ask alumni for mentoring"));
        Map<String, Object> p = jdbc.queryForList("select * from alumni_profiles where id = ?", in.profileId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Alumnus"));
        if (!Boolean.TRUE.equals(p.get("mentor_available")) || !Boolean.TRUE.equals(p.get("consent_directory"))) throw ApiException.rule("not_mentoring", "This alumnus is not offering mentoring");
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("insert into alumni_mentoring_requests (id, profile_id, student_id, message, created_at, updated_at) values (?,?,?,?, now(), now())",
                    id, in.profileId(), student, in.message().trim());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_requested", "You already have a pending request with this alumnus");
        }
        if (p.get("user_id") != null) notifications.notify((UUID) p.get("user_id"), "alumni", "A student asked you for mentoring", null, "/alumni");
        audit.record("alumni.mentoring_request", "AlumniProfile", in.profileId(), null);
        return mentoring(ctx, id);
    }

    /** Requests the current user sent (student) or received (alumnus). */
    @Transactional(readOnly = true)
    public List<MentoringRequest> mentoringRequests() {
        AuthContext ctx = currentUser.get();
        return jdbc.queryForList("""
                select m.id from alumni_mentoring_requests m join alumni_profiles a on a.id = m.profile_id join students s on s.id = m.student_id
                where a.user_id = ? or s.user_id = ? order by m.created_at desc
                """, UUID.class, ctx.userId(), ctx.userId()).stream().map(id -> mentoring(ctx, id)).toList();
    }

    /** The alumnus accepts (the student then sees their email) or declines. */
    public MentoringRequest decideMentoring(UUID id, MentoringDecision in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> m = jdbc.queryForList("""
                select m.*, a.user_id alum_user, s.user_id student_user from alumni_mentoring_requests m join alumni_profiles a on a.id = m.profile_id
                join students s on s.id = m.student_id where m.id = ? for update of m
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Request"));
        if (!ctx.isUser((UUID) m.get("alum_user"))) throw ApiException.notFound("Request");
        if (!"PENDING".equals(m.get("status"))) throw ApiException.conflict("decided", "Already answered");
        jdbc.update("update alumni_mentoring_requests set status = ?, updated_at = now() where id = ?", in.accept() ? "ACCEPTED" : "DECLINED", id);
        if (m.get("student_user") != null) notifications.notify((UUID) m.get("student_user"), "alumni", "Mentoring request " + (in.accept() ? "accepted" : "declined"), null, "/alumni");
        audit.record("alumni.mentoring_decide", "AlumniProfile", m.get("profile_id"), in.accept() ? "ACCEPTED" : "DECLINED");
        return mentoring(ctx, id);
    }

    // ================================================================== helpers

    private UUID myProfileId(AuthContext ctx) {
        return jdbc.queryForList("select id from alumni_profiles where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
    }

    private Profile profile(AuthContext ctx, UUID id) {
        return jdbc.query("""
                select a.*, p.name program from alumni_profiles a left join programs p on p.id = a.program_id where a.id = ?
                """, (rs, i) -> profile(ctx, rs), id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Alumni profile"));
    }

    private static Profile profile(AuthContext ctx, ResultSet rs) throws SQLException {
        boolean mine = rs.getObject("user_id", UUID.class) != null && ctx.isUser(rs.getObject("user_id", UUID.class));
        boolean contact = mine || rs.getBoolean("consent_contact");
        return new Profile(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("full_name"),
                contact ? rs.getString("email") : null, null, rs.getInt("graduation_year"), rs.getString("program"), rs.getString("current_org"),
                rs.getString("job_title"), rs.getString("city"), rs.getString("linkedin_url"), rs.getBoolean("consent_directory"),
                rs.getBoolean("consent_contact"), rs.getBoolean("mentor_available"), mine);
    }

    private MentoringRequest mentoring(AuthContext ctx, UUID id) {
        return jdbc.query("""
                select m.*, a.full_name alum, a.email alum_email, a.user_id alum_user, s.full_name student, s.email student_email
                from alumni_mentoring_requests m join alumni_profiles a on a.id = m.profile_id join students s on s.id = m.student_id where m.id = ?
                """, (rs, i) -> {
            // Each side sees the other's email only once the alumnus has accepted.
            boolean accepted = "ACCEPTED".equals(rs.getString("status"));
            boolean alum = ctx.isUser(rs.getObject("alum_user", UUID.class));
            String contact = !accepted ? null : alum ? rs.getString("student_email") : rs.getString("alum_email");
            return new MentoringRequest(id, rs.getObject("profile_id", UUID.class), rs.getString("alum"), rs.getString("student"), contact,
                    rs.getString("message"), rs.getString("status"), rs.getTimestamp("created_at").toInstant());
        }, id).get(0);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
