package com.college.mentoring;

import com.college.exams.AcademicRecord;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.students.StudentAccess;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Mentoring (PLAN.md section 5): advisers record meetings with their advisees, agree actions and track follow-ups.
 * The meeting summary and actions are shared with the student; adviser notes are not. Confidential counselling
 * notes are readable only by their author and holders of {@code mentoring.confidential}, and every read is audited.
 */
@Service
@Transactional
public class MentoringService {

    public record MenteeRow(UUID studentId, String rollNo, String name, String section, String adviserName,
                            LocalDate lastMeeting, int openFollowUps, LocalDate nextFollowUp, BigDecimal cgpa, int backlogs) {
    }

    public record Meeting(UUID id, LocalDate metOn, String mode, String summary, String actions, String adviserNotes,
                          LocalDate followUpOn, String followUpStatus, String followUpNote, String mentorName, long version) {
    }

    public record CounsellingNote(UUID id, String category, String note, String authorName, Instant createdAt) {
    }

    public record MenteeDetail(UUID studentId, String rollNo, String name, String program, String section, String adviserName,
                               BigDecimal cgpa, BigDecimal earnedCredits, int backlogs, List<Meeting> meetings,
                               List<CounsellingNote> counselling, boolean canRecord, boolean canSeeConfidential,
                               boolean canWriteConfidential) {
    }

    public record MyMentoring(String adviserName, String adviserEmail, List<Meeting> meetings) {
    }

    public record MeetingInput(@NotNull LocalDate metOn, @NotBlank @Pattern(regexp = "IN_PERSON|ONLINE|PHONE") String mode,
                               @NotBlank @Size(max = 4000) String summary, @Size(max = 2000) String actions,
                               @Size(max = 4000) String adviserNotes, LocalDate followUpOn) {
    }

    public record FollowUpInput(@NotBlank @Pattern(regexp = "OPEN|DONE") String status, @Size(max = 1000) String note, Long version) {
    }

    public record CounsellingInput(@NotBlank @Pattern(regexp = "ACADEMIC|PERSONAL|WELLBEING|CAREER|GENERAL") String category,
                                   @NotBlank @Size(max = 8000) String note) {
    }

    private static final Set<String> MODES = Set.of("IN_PERSON", "ONLINE", "PHONE");

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final StudentAccess access;
    private final AcademicRecord record;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public MentoringService(JdbcTemplate jdbc, CurrentUser currentUser, StudentAccess access, AcademicRecord record,
                            AuditService audit, NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.access = access;
        this.record = record;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== lists

    /** My advisees, or (for mentoring managers) every student of a department. */
    @Transactional(readOnly = true)
    public List<MenteeRow> mentees(UUID departmentId) {
        AuthContext ctx = currentUser.get();
        List<UUID> ids;
        if (departmentId != null) {
            if (!ctx.hasInDepartment("mentoring.manage", departmentId) || !(ctx.hasCollegeWide("mentoring.manage") || ctx.hasRoleInDepartment("HOD", departmentId))) {
                throw ApiException.forbidden("You cannot see mentoring for that department");
            }
            ids = jdbc.queryForList("""
                    select s.id from students s join programs p on p.id = s.program_id where p.department_id = ? and s.status = 'ACTIVE' order by s.roll_no
                    """, UUID.class, departmentId);
        } else {
            ids = jdbc.queryForList("""
                    select a.student_id from adviser_assignments a join staff st on st.id = a.staff_id join students s on s.id = a.student_id
                    where st.user_id = ? and a.active order by s.roll_no
                    """, UUID.class, ctx.userId());
        }
        return ids.stream().map(this::row).toList();
    }

    private MenteeRow row(UUID studentId) {
        AcademicRecord.Standing st = record.standing(studentId);
        return jdbc.queryForObject("""
                select s.roll_no, s.full_name, sec.name,
                  (select u.display_name from adviser_assignments a join staff sf on sf.id = a.staff_id join users u on u.id = sf.user_id
                   where a.student_id = s.id and a.active limit 1),
                  (select max(met_on) from mentoring_meetings where student_id = s.id),
                  (select count(*) from mentoring_meetings where student_id = s.id and follow_up_status = 'OPEN'),
                  (select min(follow_up_on) from mentoring_meetings where student_id = s.id and follow_up_status = 'OPEN')
                from students s left join sections sec on sec.id = s.section_id where s.id = ?
                """, (rs, i) -> new MenteeRow(studentId, rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, LocalDate.class), rs.getInt(6), rs.getObject(7, LocalDate.class), st.cgpa(), st.backlogs()), studentId);
    }

    @Transactional(readOnly = true)
    public MenteeDetail detail(UUID studentId) {
        AuthContext ctx = currentUser.get();
        requireMentor(ctx, studentId);
        boolean confidential = canSeeConfidential(ctx);
        List<CounsellingNote> notes = jdbc.query("""
                select n.id, n.category, n.note, u.display_name, n.created_at, n.author_id from counselling_notes n join users u on u.id = n.author_id
                where n.student_id = ? order by n.created_at desc
                """, (rs, i) -> confidential || ctx.userId().equals(rs.getObject(6, UUID.class))
                ? new CounsellingNote(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant())
                : null, studentId).stream().filter(n -> n != null).toList();
        if (!notes.isEmpty()) audit.record("counselling.view", "Student", studentId, notes.size() + " confidential note(s) viewed");
        AcademicRecord.Standing st = record.standing(studentId);
        return jdbc.queryForObject("""
                select s.roll_no, s.full_name, p.name, sec.name,
                  (select u.display_name from adviser_assignments a join staff sf on sf.id = a.staff_id join users u on u.id = sf.user_id
                   where a.student_id = s.id and a.active limit 1)
                from students s join programs p on p.id = s.program_id left join sections sec on sec.id = s.section_id where s.id = ?
                """, (rs, i) -> new MenteeDetail(studentId, rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                st.cgpa(), st.earnedCredits(), st.backlogs(), meetings(studentId, true), notes, true, confidential, true), studentId);
    }

    /** The student's own view: their adviser and the shared part of each meeting. */
    @Transactional(readOnly = true)
    public MyMentoring mine() {
        AuthContext ctx = currentUser.get();
        UUID studentId = jdbc.queryForList("select id from students where user_id = ?", UUID.class, ctx.userId()).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Student record"));
        List<String[]> adviser = jdbc.query("""
                select u.display_name, u.email from adviser_assignments a join staff sf on sf.id = a.staff_id join users u on u.id = sf.user_id
                where a.student_id = ? and a.active
                """, (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}, studentId);
        return new MyMentoring(adviser.isEmpty() ? null : adviser.get(0)[0], adviser.isEmpty() ? null : adviser.get(0)[1], meetings(studentId, false));
    }

    // ================================================================== recording

    public MenteeDetail recordMeeting(UUID studentId, MeetingInput in) {
        AuthContext ctx = currentUser.get();
        requireMentor(ctx, studentId);
        LocalDate today = LocalDate.now(props.zone());
        if (in.metOn().isAfter(today)) throw ApiException.badRequest("future_meeting", "Record meetings that have taken place");
        if (in.followUpOn() != null && in.followUpOn().isBefore(in.metOn())) throw ApiException.badRequest("invalid_follow_up", "The follow-up date is before the meeting");
        if (!MODES.contains(in.mode())) throw ApiException.badRequest("invalid_mode", "Unknown meeting mode");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into mentoring_meetings (id, student_id, mentor_user_id, met_on, mode, summary, actions, adviser_notes, follow_up_on,
                  follow_up_status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?, now(), now())
                """, id, studentId, ctx.userId(), in.metOn(), in.mode(), in.summary().trim(), blank(in.actions()), blank(in.adviserNotes()),
                in.followUpOn(), in.followUpOn() == null ? "NONE" : "OPEN");
        audit.record("mentoring.meeting", "Student", studentId, "Meeting on " + in.metOn());
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId).forEach(u ->
                notifications.notify(u, "mentoring", "Mentoring meeting notes from " + ctx.displayName(), null, "/mentoring/me"));
        return detail(studentId);
    }

    public MenteeDetail updateFollowUp(UUID meetingId, FollowUpInput in) {
        AuthContext ctx = currentUser.get();
        UUID studentId = jdbc.queryForList("select student_id from mentoring_meetings where id = ?", UUID.class, meetingId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Meeting"));
        requireMentor(ctx, studentId);
        int n = jdbc.update("""
                update mentoring_meetings set follow_up_status = ?, follow_up_note = ?, updated_at = now(), version = version + 1
                where id = ? and follow_up_status <> 'NONE' and (cast(? as bigint) is null or version = ?)
                """, in.status(), blank(in.note()), meetingId, in.version(), in.version());
        if (n == 0) throw ApiException.conflict("stale_or_no_follow_up", "The meeting has no follow-up, or it was changed by someone else");
        audit.record("mentoring.follow_up", "Student", studentId, in.status());
        return detail(studentId);
    }

    public MenteeDetail addCounsellingNote(UUID studentId, CounsellingInput in) {
        AuthContext ctx = currentUser.get();
        requireMentor(ctx, studentId);
        jdbc.update("insert into counselling_notes (id, student_id, author_id, category, note, created_at) values (?,?,?,?,?, now())",
                UUID.randomUUID(), studentId, ctx.userId(), in.category(), in.note().trim());
        audit.record("counselling.create", "Student", studentId, in.category());
        return detail(studentId);
    }

    // ================================================================== access

    /** Active adviser, a counsellor, the department's HOD (with mentoring.manage) or a college-wide manager. */
    boolean canMentor(AuthContext ctx, UUID studentId) {
        if (access.advises(ctx.userId(), studentId)) return true;
        if (ctx.hasCollegeWide("mentoring.manage")) return true;
        UUID dept = jdbc.queryForList("select p.department_id from students s join programs p on p.id = s.program_id where s.id = ?",
                UUID.class, studentId).stream().findFirst().orElse(null);
        return dept != null && ctx.hasRoleInDepartment("HOD", dept) && ctx.hasInDepartment("mentoring.manage", dept);
    }

    private void requireMentor(AuthContext ctx, UUID studentId) {
        Integer exists = jdbc.queryForObject("select count(*) from students where id = ?", Integer.class, studentId);
        if (exists == null || exists == 0 || !canMentor(ctx, studentId)) throw ApiException.notFound("Mentee");
    }

    private static boolean canSeeConfidential(AuthContext ctx) {
        return ctx.hasCollegeWide("mentoring.confidential");
    }

    private List<Meeting> meetings(UUID studentId, boolean mentorView) {
        return jdbc.query("""
                select m.*, u.display_name mentor from mentoring_meetings m join users u on u.id = m.mentor_user_id
                where m.student_id = ? order by m.met_on desc, m.created_at desc
                """, (rs, i) -> meeting(rs, mentorView), studentId);
    }

    private static Meeting meeting(ResultSet rs, boolean mentorView) throws SQLException {
        return new Meeting(rs.getObject("id", UUID.class), rs.getObject("met_on", LocalDate.class), rs.getString("mode"), rs.getString("summary"),
                rs.getString("actions"), mentorView ? rs.getString("adviser_notes") : null, rs.getObject("follow_up_on", LocalDate.class),
                rs.getString("follow_up_status"), rs.getString("follow_up_note"), rs.getString("mentor"), rs.getLong("version"));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
