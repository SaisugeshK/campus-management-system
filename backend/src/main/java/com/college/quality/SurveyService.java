package com.college.quality;

import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Course/faculty feedback and general surveys (PLAN.md section 5, Quality). Who answered is stored apart from what
 * they answered, so anonymous answers cannot be traced; each person answers once (per class for course feedback).
 * Results are restricted: quality staff see everything; a teacher sees only ratings for their own classes, only
 * after the survey closes and only when enough people answered (the survey's minimum) to keep answers anonymous.
 */
@Service
@Transactional
public class SurveyService {

    public record QuestionInput(@NotBlank @Size(max = 500) String text, @NotBlank @Pattern(regexp = "RATING|TEXT|CHOICE") String qtype,
                                @Size(max = 1000) String options, boolean required) {
    }

    public record SurveyInput(@NotBlank @Size(max = 300) String title, @Size(max = 2000) String description,
                              @NotBlank @Pattern(regexp = "COURSE_FEEDBACK|GENERAL") String kind,
                              @NotBlank @Pattern(regexp = "STUDENTS|STAFF|ALL") String audience, UUID termId, UUID departmentId,
                              boolean anonymous, @Min(1) @Max(100) Integer minResponses, @NotNull Instant opensAt, @NotNull Instant closesAt,
                              @NotEmpty @Size(max = 40) List<@Valid QuestionInput> questions, Long version) {
    }

    public record Question(UUID id, int seq, String text, String qtype, List<String> options, boolean required) {
    }

    public record Target(UUID offeringId, String label, String teacherName, boolean answered) {
    }

    public record SurveyView(UUID id, String title, String description, String kind, String audience, UUID termId, String termName,
                             UUID departmentId, String departmentName, boolean anonymous, int minResponses, Instant opensAt, Instant closesAt,
                             String status, boolean acceptingAnswers, int responses, List<Question> questions, List<Target> myTargets,
                             boolean canEdit, boolean canSeeResults, long version) {
    }

    public record AnswerInput(@NotNull UUID questionId, @Min(1) @Max(5) Integer rating, @Size(max = 200) String choice, @Size(max = 4000) String text) {
    }

    public record SubmitInput(UUID offeringId, @NotNull List<@Valid AnswerInput> answers) {
    }

    public record QuestionResult(UUID questionId, String text, String qtype, BigDecimal averageRating, Map<String, Integer> counts,
                                 List<String> comments) {
    }

    public record GroupResult(UUID offeringId, String label, String teacherName, int responses, boolean suppressed, List<QuestionResult> questions) {
    }

    public record Results(UUID surveyId, String title, int responses, int minResponses, boolean fullAccess, List<GroupResult> groups) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;

    public SurveyService(JdbcTemplate jdbc, CurrentUser currentUser, AuditService audit, NotificationService notifications) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ================================================================== managing

    /** Survey managers see every survey; others see surveys open to them and closed course feedback for their classes. */
    @Transactional(readOnly = true)
    public List<SurveyView> list() {
        AuthContext ctx = currentUser.get();
        if (ctx.has("surveys.manage") || ctx.has("quality.results")) {
            return jdbc.queryForList("select id from surveys order by opens_at desc limit 200", UUID.class).stream().map(id -> view(ctx, id)).toList();
        }
        List<UUID> ids = new ArrayList<>(jdbc.queryForList("""
                select id from surveys where status = 'OPEN' and opens_at <= now() and closes_at > now() order by closes_at
                """, UUID.class).stream().filter(id -> !targetsFor(ctx, id).isEmpty() || isGeneralFor(ctx, id)).toList());
        ids.addAll(jdbc.queryForList("""
                select distinct sv.id from surveys sv join course_offerings o on o.term_id = sv.term_id join staff st on st.id = o.staff_id
                where sv.kind = 'COURSE_FEEDBACK' and (sv.status = 'CLOSED' or sv.closes_at <= now()) and sv.status <> 'DRAFT' and st.user_id = ?
                """, UUID.class, ctx.userId()));
        return ids.stream().distinct().map(id -> view(ctx, id)).toList();
    }

    @Transactional(readOnly = true)
    public SurveyView detail(UUID id) {
        AuthContext ctx = currentUser.get();
        SurveyView v = view(ctx, id);
        if (!v.canEdit() && !v.canSeeResults() && v.myTargets().isEmpty() && !isGeneralFor(ctx, id)) throw ApiException.notFound("Survey");
        if (!v.canEdit() && "DRAFT".equals(v.status())) throw ApiException.notFound("Survey");
        return v;
    }

    public SurveyView save(UUID id, SurveyInput in) {
        AuthContext ctx = currentUser.require("surveys.manage");
        if (!in.closesAt().isAfter(in.opensAt())) throw ApiException.badRequest("invalid_dates", "The survey must close after it opens");
        if ("COURSE_FEEDBACK".equals(in.kind())) {
            if (in.termId() == null) throw ApiException.badRequest("term_required", "Course feedback needs a semester");
            if (!"STUDENTS".equals(in.audience())) throw ApiException.badRequest("students_only", "Course feedback is answered by students");
        }
        for (QuestionInput q : in.questions()) {
            if ("CHOICE".equals(q.qtype()) && options(q.options()).size() < 2) throw ApiException.badRequest("options_required", "Choice questions need at least two options separated by |");
        }
        int min = in.minResponses() == null ? 5 : in.minResponses();
        if (id == null) {
            id = UUID.randomUUID();
            jdbc.update("""
                    insert into surveys (id, title, description, kind, audience, term_id, department_id, anonymous, min_responses, opens_at, closes_at,
                      created_by, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, in.title().trim(), blank(in.description()), in.kind(), in.audience(), in.termId(), in.departmentId(), in.anonymous(), min,
                    Timestamp.from(in.opensAt()), Timestamp.from(in.closesAt()), ctx.userId());
        } else {
            Map<String, Object> s = lock(id);
            if (!"DRAFT".equals(s.get("status"))) throw ApiException.rule("not_draft", "Only draft surveys can be changed; close it and create a new one");
            if (in.version() == null || in.version() != ((Number) s.get("version")).longValue()) throw ApiException.conflict("stale", "The survey was changed by someone else. Reload and try again.");
            jdbc.update("""
                    update surveys set title = ?, description = ?, kind = ?, audience = ?, term_id = ?, department_id = ?, anonymous = ?, min_responses = ?,
                      opens_at = ?, closes_at = ?, updated_at = now(), version = version + 1 where id = ?
                    """, in.title().trim(), blank(in.description()), in.kind(), in.audience(), in.termId(), in.departmentId(), in.anonymous(), min,
                    Timestamp.from(in.opensAt()), Timestamp.from(in.closesAt()), id);
            jdbc.update("delete from survey_questions where survey_id = ?", id);
        }
        int seq = 1;
        for (QuestionInput q : in.questions()) {
            jdbc.update("insert into survey_questions (id, survey_id, seq, text, qtype, options, required) values (?,?,?,?,?,?,?)",
                    UUID.randomUUID(), id, seq++, q.text().trim(), q.qtype(), "CHOICE".equals(q.qtype()) ? String.join("|", options(q.options())) : null, q.required());
        }
        audit.record("survey.save", "Survey", id, in.title());
        return view(ctx, id);
    }

    public SurveyView setStatus(UUID id, String status) {
        AuthContext ctx = currentUser.require("surveys.manage");
        Map<String, Object> s = lock(id);
        String from = (String) s.get("status");
        if ("OPEN".equals(status) && !"DRAFT".equals(from)) throw ApiException.rule("invalid_transition", "Only draft surveys can be opened");
        if ("CLOSED".equals(status) && !"OPEN".equals(from)) throw ApiException.rule("invalid_transition", "Only open surveys can be closed");
        if (!Set.of("OPEN", "CLOSED").contains(status)) throw ApiException.badRequest("invalid_status", "Use OPEN or CLOSED");
        jdbc.update("update surveys set status = ?, updated_at = now(), version = version + 1 where id = ?", status, id);
        audit.record("survey.status", "Survey", id, status);
        if ("OPEN".equals(status)) announce(id);
        return view(ctx, id);
    }

    private void announce(UUID id) {
        Map<String, Object> s = jdbc.queryForMap("select title, audience, department_id from surveys where id = ?", id);
        String audience = (String) s.get("audience");
        UUID dept = (UUID) s.get("department_id");
        List<UUID> users = jdbc.queryForList("""
                select u.id from users u where u.status = 'ACTIVE' and (
                  (? in ('STUDENTS','ALL') and exists (select 1 from students st join programs p on p.id = st.program_id
                       where st.user_id = u.id and st.status = 'ACTIVE' and (cast(? as uuid) is null or p.department_id = ?)))
                  or (? in ('STAFF','ALL') and exists (select 1 from staff sf where sf.user_id = u.id and sf.status <> 'EXITED'
                       and (cast(? as uuid) is null or sf.department_id = ?))))
                """, UUID.class, audience, dept, dept, audience, dept, dept);
        for (UUID u : users) notifications.notify(u, "survey", "Your feedback is requested: " + s.get("title"), null, "/surveys/" + id, "survey:" + id);
    }

    // ================================================================== answering

    public SurveyView submit(UUID id, SubmitInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> s = jdbc.queryForList("select * from surveys where id = ?", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Survey"));
        Instant now = Instant.now();
        if (!"OPEN".equals(s.get("status")) || inst(s.get("opens_at")).isAfter(now) || !inst(s.get("closes_at")).isAfter(now)) {
            throw ApiException.rule("not_open", "This survey is not taking answers");
        }
        UUID key;
        if ("COURSE_FEEDBACK".equals(s.get("kind"))) {
            if (in.offeringId() == null || targetsFor(ctx, id).stream().noneMatch(t -> t.offeringId().equals(in.offeringId()))) {
                throw ApiException.notFound("Class for this survey");
            }
            key = in.offeringId();
        } else {
            if (!isGeneralFor(ctx, id)) throw ApiException.notFound("Survey");
            key = id;
        }
        List<Question> questions = questions(id);
        Map<UUID, AnswerInput> byQ = new HashMap<>();
        for (AnswerInput a : in.answers()) byQ.put(a.questionId(), a);
        for (Question q : questions) {
            AnswerInput a = byQ.get(q.id());
            boolean empty = a == null || switch (q.qtype()) {
                case "RATING" -> a.rating() == null;
                case "CHOICE" -> a.choice() == null || a.choice().isBlank();
                default -> a.text() == null || a.text().isBlank();
            };
            if (empty && q.required()) throw ApiException.badRequest("answer_required", "Please answer: " + q.text());
            if (!empty && "CHOICE".equals(q.qtype()) && !q.options().contains(a.choice())) throw ApiException.badRequest("invalid_choice", "Choose one of the options for: " + q.text());
        }
        if (byQ.keySet().stream().anyMatch(k -> questions.stream().noneMatch(q -> q.id().equals(k)))) throw ApiException.badRequest("unknown_question", "An answer does not belong to this survey");
        try {
            jdbc.update("insert into survey_participation (survey_id, user_id, offering_key, submitted_at) values (?,?,?, current_date)", id, ctx.userId(), key);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_answered", "You have already answered this survey");
        }
        UUID response = UUID.randomUUID();
        jdbc.update("insert into survey_responses (id, survey_id, offering_id, respondent, created_on) values (?,?,?,?, current_date)",
                response, id, "COURSE_FEEDBACK".equals(s.get("kind")) ? in.offeringId() : null, Boolean.TRUE.equals(s.get("anonymous")) ? null : ctx.userId());
        for (Question q : questions) {
            AnswerInput a = byQ.get(q.id());
            if (a == null) continue;
            jdbc.update("insert into survey_answers (response_id, question_id, rating, choice, text) values (?,?,?,?,?)", response, q.id(),
                    "RATING".equals(q.qtype()) ? a.rating() : null, "CHOICE".equals(q.qtype()) ? a.choice() : null,
                    "TEXT".equals(q.qtype()) ? blank(a.text()) : null);
        }
        // Not audited with the response id, so the audit log cannot link a person to their answers.
        return view(ctx, id);
    }

    // ================================================================== results

    @Transactional(readOnly = true)
    public Results results(UUID id) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> s = jdbc.queryForList("select * from surveys where id = ?", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Survey"));
        boolean full = fullAccess(ctx, (UUID) s.get("department_id"));
        int min = (Integer) s.get("min_responses");
        boolean closed = "CLOSED".equals(s.get("status")) || !inst(s.get("closes_at")).isAfter(Instant.now());
        List<GroupResult> groups = new ArrayList<>();
        List<Question> questions = questions(id);
        if ("COURSE_FEEDBACK".equals(s.get("kind"))) {
            List<Map<String, Object>> offerings = jdbc.queryForList("""
                    select o.id, sub.code || ' ' || sub.name || ' — ' || sec.name label, u.display_name teacher, st.user_id teacher_user
                    from course_offerings o join subjects sub on sub.id = o.subject_id join sections sec on sec.id = o.section_id
                    join staff st on st.id = o.staff_id join users u on u.id = st.user_id
                    where o.term_id = ? and exists (select 1 from survey_responses r where r.survey_id = ? and r.offering_id = o.id)
                    order by label
                    """, s.get("term_id"), id);
            for (Map<String, Object> o : offerings) {
                boolean mine = ctx.isUser((UUID) o.get("teacher_user"));
                if (!full && !mine) continue;
                if (!full && !closed) throw ApiException.rule("not_closed", "Results are shown after the survey closes");
                groups.add(group(id, (UUID) o.get("id"), (String) o.get("label"), (String) o.get("teacher"), questions, min, full));
            }
            if (!full && groups.isEmpty()) throw ApiException.notFound("Results");
        } else {
            if (!full) throw ApiException.forbidden("Survey results are restricted to quality staff");
            groups.add(group(id, null, null, null, questions, min, true));
        }
        audit.record("survey.results_view", "Survey", id, full ? "full" : "own classes");
        Integer total = jdbc.queryForObject("select count(*) from survey_responses where survey_id = ?", Integer.class, id);
        return new Results(id, (String) s.get("title"), total == null ? 0 : total, min, full, groups);
    }

    private GroupResult group(UUID surveyId, UUID offeringId, String label, String teacher, List<Question> questions, int min, boolean full) {
        Integer n = jdbc.queryForObject("""
                select count(*) from survey_responses where survey_id = ? and (cast(? as uuid) is null or offering_id = ?)
                """, Integer.class, surveyId, offeringId, offeringId);
        int responses = n == null ? 0 : n;
        boolean suppressed = !full && responses < min;
        List<QuestionResult> qs = new ArrayList<>();
        if (!suppressed) {
            for (Question q : questions) {
                Map<String, Integer> counts = new LinkedHashMap<>();
                BigDecimal avg = null;
                List<String> comments = List.of();
                String filter = " from survey_answers a join survey_responses r on r.id = a.response_id where a.question_id = ? and (cast(? as uuid) is null or r.offering_id = ?)";
                switch (q.qtype()) {
                    case "RATING" -> {
                        avg = jdbc.queryForObject("select round(avg(a.rating), 2)" + filter, BigDecimal.class, q.id(), offeringId, offeringId);
                        for (int i = 1; i <= 5; i++) counts.put(String.valueOf(i), 0);
                        jdbc.query("select a.rating, count(*)" + filter + " and a.rating is not null group by a.rating",
                                rs -> {
                                    counts.put(String.valueOf(rs.getInt(1)), rs.getInt(2));
                                }, q.id(), offeringId, offeringId);
                    }
                    case "CHOICE" -> {
                        for (String o : q.options()) counts.put(o, 0);
                        jdbc.query("select a.choice, count(*)" + filter + " and a.choice is not null group by a.choice",
                                rs -> {
                                    counts.put(rs.getString(1), rs.getInt(2));
                                }, q.id(), offeringId, offeringId);
                    }
                    default -> {
                        // Free-text comments can identify people; only quality staff read them.
                        if (full) comments = jdbc.queryForList("select a.text" + filter + " and a.text is not null order by random() limit 200",
                                String.class, q.id(), offeringId, offeringId);
                    }
                }
                qs.add(new QuestionResult(q.id(), q.text(), q.qtype(), avg == null ? null : avg.setScale(2, RoundingMode.HALF_UP), counts, comments));
            }
        }
        return new GroupResult(offeringId, label, teacher, responses, suppressed, qs);
    }

    // ================================================================== helpers

    private SurveyView view(AuthContext ctx, UUID id) {
        Map<String, Object> s = jdbc.queryForList("""
                select sv.*, t.name term_name, d.name dept_name, (select count(*) from survey_responses r where r.survey_id = sv.id) responses
                from surveys sv left join terms t on t.id = sv.term_id left join departments d on d.id = sv.department_id where sv.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Survey"));
        Instant now = Instant.now();
        boolean accepting = "OPEN".equals(s.get("status")) && !inst(s.get("opens_at")).isAfter(now) && inst(s.get("closes_at")).isAfter(now);
        List<Target> targets = "COURSE_FEEDBACK".equals(s.get("kind")) ? targetsFor(ctx, id) : List.of();
        if ("GENERAL".equals(s.get("kind")) && isGeneralFor(ctx, id)) {
            Integer done = jdbc.queryForObject("select count(*) from survey_participation where survey_id = ? and user_id = ?", Integer.class, id, ctx.userId());
            targets = List.of(new Target(null, (String) s.get("title"), null, done != null && done > 0));
        }
        boolean manager = ctx.has("surveys.manage");
        boolean results = fullAccess(ctx, (UUID) s.get("department_id")) || ("COURSE_FEEDBACK".equals(s.get("kind")) && !"DRAFT".equals(s.get("status"))
                && teachesInTerm(ctx, (UUID) s.get("term_id")));
        return new SurveyView(id, (String) s.get("title"), (String) s.get("description"), (String) s.get("kind"), (String) s.get("audience"),
                (UUID) s.get("term_id"), (String) s.get("term_name"), (UUID) s.get("department_id"), (String) s.get("dept_name"),
                (Boolean) s.get("anonymous"), (Integer) s.get("min_responses"), inst(s.get("opens_at")), inst(s.get("closes_at")),
                (String) s.get("status"), accepting, ((Number) s.get("responses")).intValue(), questions(id), targets,
                manager && "DRAFT".equals(s.get("status")), results, ((Number) s.get("version")).longValue());
    }

    /** The classes a student gives course feedback on: their section's classes in the term, electives only if registered. */
    private List<Target> targetsFor(AuthContext ctx, UUID surveyId) {
        Map<String, Object> s = jdbc.queryForMap("select kind, term_id, department_id from surveys where id = ?", surveyId);
        if (!"COURSE_FEEDBACK".equals(s.get("kind"))) return List.of();
        return jdbc.query("""
                select o.id, sub.code || ' ' || sub.name, u.display_name,
                  exists (select 1 from survey_participation sp where sp.survey_id = ? and sp.user_id = ? and sp.offering_key = o.id)
                from students st join programs p on p.id = st.program_id join course_offerings o on o.section_id = st.section_id
                join subjects sub on sub.id = o.subject_id join staff sf on sf.id = o.staff_id join users u on u.id = sf.user_id
                where st.user_id = ? and st.status = 'ACTIVE' and o.term_id = ? and (cast(? as uuid) is null or p.department_id = ?)
                  and (not exists (select 1 from subject_registrations r where r.term_id = o.term_id and r.subject_id = o.subject_id and r.category = 'ELECTIVE')
                       or exists (select 1 from subject_registrations r where r.student_id = st.id and r.term_id = o.term_id
                                  and r.subject_id = o.subject_id and r.status = 'APPROVED'))
                order by sub.code
                """, (rs, i) -> new Target(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4)),
                surveyId, ctx.userId(), ctx.userId(), s.get("term_id"), s.get("department_id"), s.get("department_id"));
    }

    private boolean isGeneralFor(AuthContext ctx, UUID surveyId) {
        Map<String, Object> s = jdbc.queryForMap("select kind, audience, department_id, status from surveys where id = ?", surveyId);
        if (!"GENERAL".equals(s.get("kind")) || "DRAFT".equals(s.get("status"))) return false;
        String audience = (String) s.get("audience");
        UUID dept = (UUID) s.get("department_id");
        Integer n = jdbc.queryForObject("""
                select count(*) from users u where u.id = ? and (
                  (? in ('STUDENTS','ALL') and exists (select 1 from students st join programs p on p.id = st.program_id
                       where st.user_id = u.id and st.status = 'ACTIVE' and (cast(? as uuid) is null or p.department_id = ?)))
                  or (? in ('STAFF','ALL') and exists (select 1 from staff sf where sf.user_id = u.id and sf.status <> 'EXITED'
                       and (cast(? as uuid) is null or sf.department_id = ?))))
                """, Integer.class, ctx.userId(), audience, dept, dept, audience, dept, dept);
        return n != null && n > 0;
    }

    private boolean teachesInTerm(AuthContext ctx, UUID termId) {
        if (termId == null) return false;
        Integer n = jdbc.queryForObject("""
                select count(*) from course_offerings o join staff st on st.id = o.staff_id where o.term_id = ? and st.user_id = ?
                """, Integer.class, termId, ctx.userId());
        return n != null && n > 0;
    }

    private static boolean fullAccess(AuthContext ctx, UUID dept) {
        return dept == null ? ctx.hasCollegeWide("quality.results") : ctx.hasInDepartment("quality.results", dept);
    }

    private List<Question> questions(UUID surveyId) {
        return jdbc.query("select * from survey_questions where survey_id = ? order by seq", (rs, i) -> new Question(rs.getObject("id", UUID.class),
                rs.getInt("seq"), rs.getString("text"), rs.getString("qtype"), options(rs.getString("options")), rs.getBoolean("required")), surveyId);
    }

    private Map<String, Object> lock(UUID id) {
        return jdbc.queryForList("select * from surveys where id = ? for update", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Survey"));
    }

    private static List<String> options(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split("\\|")).map(String::trim).filter(o -> !o.isEmpty()).distinct().toList();
    }

    private static Instant inst(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        return (Instant) o;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
