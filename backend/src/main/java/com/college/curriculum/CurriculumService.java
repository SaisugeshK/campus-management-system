package com.college.curriculum;

import com.college.academics.OfferingAccess;
import com.college.approvals.ApprovalDtos;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.curriculum.CurriculumDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Versioned curricula (PLAN.md 6.6): proposal → academic review (CURRICULUM approval route) → approved version →
 * batch mapping. Approved versions are immutable; changes start a new version based on the old one, and batches keep
 * the version they were mapped to. Also lesson plans with completion tracking per class allocation.
 */
@Service
@Transactional
public class CurriculumService {

    static final String SUBJECT = "CurriculumVersion";
    static final String REQUEST_TYPE = "CURRICULUM";

    private final CurriculumVersionRepository versions;
    private final LessonPlanRepository lessons;
    private final ApprovalService approvals;
    private final OfferingAccess offerings;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public CurriculumService(CurriculumVersionRepository versions, LessonPlanRepository lessons, ApprovalService approvals,
                             OfferingAccess offerings, CurrentUser currentUser, AuditService audit,
                             NotificationService notifications, Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.versions = versions;
        this.lessons = lessons;
        this.approvals = approvals;
        this.offerings = offerings;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== versions

    @Transactional(readOnly = true)
    public List<VersionSummary> list(UUID programId) {
        requireView();
        List<CurriculumVersion> list = programId == null ? versions.findAllByOrderByProgramIdAscVersionNoDesc()
                : versions.findByProgramIdOrderByVersionNoDesc(programId);
        return list.stream().map(this::summary).toList();
    }

    @Transactional(readOnly = true)
    public VersionDetail detail(UUID id) {
        AuthContext ctx = requireView();
        CurriculumVersion v = get(id);
        return detailOf(ctx, v);
    }

    public VersionDetail create(NewVersionInput in) {
        AuthContext ctx = requirePropose(departmentOfProgram(in.programId()));
        CurriculumVersion v = new CurriculumVersion();
        v.setProgramId(in.programId());
        v.setVersionNo(versions.maxVersion(in.programId()) + 1);
        v.setTitle(in.title().trim());
        v.setEffectiveFromYear(in.effectiveFromYear());
        v.setMinCredits(in.minCredits());
        v.setNotes(blankToNull(in.notes()));
        v.setCreatedBy(ctx.userId());
        if (in.basedOnId() != null) {
            CurriculumVersion base = get(in.basedOnId());
            if (!base.getProgramId().equals(in.programId())) throw ApiException.badRequest("program_mismatch", "The base version belongs to another program");
            v.setBasedOnId(base.getId());
            if (v.getMinCredits() == null) v.setMinCredits(base.getMinCredits());
        }
        v = versions.saveAndFlush(v);
        if (in.basedOnId() != null) copySubjects(in.basedOnId(), v.getId());
        audit.record("curriculum.create", SUBJECT, v.getId(), "v" + v.getVersionNo() + " " + v.getTitle());
        return detailOf(ctx, v);
    }

    public VersionDetail update(UUID id, VersionUpdate in) {
        CurriculumVersion v = lockEditable(id);
        AuthContext ctx = requirePropose(departmentOfProgram(v.getProgramId()));
        if (!v.getVersion().equals(in.version())) throw ApiException.conflict("stale", "The curriculum was changed by someone else. Reload and try again.");
        v.setTitle(in.title().trim());
        v.setEffectiveFromYear(in.effectiveFromYear());
        v.setMinCredits(in.minCredits());
        v.setNotes(blankToNull(in.notes()));
        versions.save(v);
        audit.record("curriculum.update", SUBJECT, id, v.getTitle());
        return detailOf(ctx, v);
    }

    public VersionDetail saveSubject(UUID id, UUID curriculumSubjectId, SubjectInput in) {
        CurriculumVersion v = lockEditable(id);
        AuthContext ctx = requirePropose(departmentOfProgram(v.getProgramId()));
        if ("ELECTIVE".equals(in.category()) && (in.electiveGroup() == null || in.electiveGroup().isBlank())) {
            throw ApiException.badRequest("elective_group_required", "Electives need a group name; students pick one subject per group");
        }
        Integer exists = jdbc.queryForObject("select count(*) from subjects where id = ?", Integer.class, in.subjectId());
        if (exists == null || exists == 0) throw ApiException.notFound("Subject");
        UUID csId = curriculumSubjectId;
        String group = "ELECTIVE".equals(in.category()) ? in.electiveGroup().trim() : null;
        if (csId == null) {
            Integer dup = jdbc.queryForObject("select count(*) from curriculum_subjects where curriculum_version_id = ? and subject_id = ?",
                    Integer.class, id, in.subjectId());
            if (dup != null && dup > 0) throw ApiException.conflict("duplicate_subject", "This subject is already in the curriculum");
            csId = UUID.randomUUID();
            jdbc.update("""
                    insert into curriculum_subjects (id, curriculum_version_id, subject_id, term_no, category, credits, elective_group, created_at)
                    values (?,?,?,?,?,?,?, now())
                    """, csId, id, in.subjectId(), in.termNo(), in.category(), in.credits(), group);
        } else {
            int n = jdbc.update("""
                    update curriculum_subjects set subject_id = ?, term_no = ?, category = ?, credits = ?, elective_group = ?
                    where id = ? and curriculum_version_id = ?
                    """, in.subjectId(), in.termNo(), in.category(), in.credits(), group, csId, id);
            if (n == 0) throw ApiException.notFound("Curriculum subject");
        }
        // Prerequisites must be subjects of an earlier term in the same curriculum.
        jdbc.update("delete from curriculum_prerequisites where curriculum_subject_id = ?", csId);
        if (in.prerequisiteIds() != null) {
            for (UUID pre : in.prerequisiteIds()) {
                if (pre.equals(in.subjectId())) throw ApiException.badRequest("self_prerequisite", "A subject cannot be its own prerequisite");
                Integer earlier = jdbc.queryForObject("""
                        select count(*) from curriculum_subjects where curriculum_version_id = ? and subject_id = ? and term_no < ?
                        """, Integer.class, id, pre, in.termNo());
                if (earlier == null || earlier == 0) {
                    throw ApiException.rule("prerequisite_not_earlier", "Prerequisites must be subjects of an earlier semester in this curriculum");
                }
                jdbc.update("insert into curriculum_prerequisites (curriculum_subject_id, prerequisite_subject_id) values (?,?)", csId, pre);
            }
        }
        jdbc.update("delete from course_outcomes where curriculum_subject_id = ?", csId);
        if (in.outcomes() != null) {
            for (OutcomeInput o : in.outcomes()) {
                jdbc.update("insert into course_outcomes (id, curriculum_subject_id, code, description, created_at) values (?,?,?,?, now())",
                        UUID.randomUUID(), csId, o.code().trim().toUpperCase(), o.description().trim());
            }
        }
        audit.record("curriculum.subject_save", SUBJECT, id, lookups.subjects(List.of(in.subjectId())).get(in.subjectId()));
        return detailOf(ctx, v);
    }

    public VersionDetail removeSubject(UUID id, UUID curriculumSubjectId) {
        CurriculumVersion v = lockEditable(id);
        AuthContext ctx = requirePropose(departmentOfProgram(v.getProgramId()));
        UUID subject = jdbc.queryForList("select subject_id from curriculum_subjects where id = ? and curriculum_version_id = ?",
                UUID.class, curriculumSubjectId, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Curriculum subject"));
        Integer dependants = jdbc.queryForObject("""
                select count(*) from curriculum_prerequisites p join curriculum_subjects cs on cs.id = p.curriculum_subject_id
                where cs.curriculum_version_id = ? and p.prerequisite_subject_id = ?
                """, Integer.class, id, subject);
        if (dependants != null && dependants > 0) throw ApiException.rule("in_use_as_prerequisite", "Another subject lists this one as a prerequisite");
        jdbc.update("delete from curriculum_subjects where id = ?", curriculumSubjectId);
        audit.record("curriculum.subject_remove", SUBJECT, id, String.valueOf(subject));
        return detailOf(ctx, v);
    }

    /** Sends the version for academic review (HOD, then principal) through the approval engine. */
    public VersionDetail submit(UUID id) {
        CurriculumVersion v = lockEditable(id);
        UUID dept = departmentOfProgram(v.getProgramId());
        AuthContext ctx = requirePropose(dept);
        Integer subjects = jdbc.queryForObject("select count(*) from curriculum_subjects where curriculum_version_id = ?", Integer.class, id);
        if (subjects == null || subjects == 0) throw ApiException.rule("empty_curriculum", "Add subjects before submitting");
        String title = "Curriculum " + programCode(v.getProgramId()) + " v" + v.getVersionNo() + ": " + v.getTitle();
        if ("RETURNED".equals(v.getStatus()) && v.getApprovalRequestId() != null) {
            ApprovalRequest ar = approvals.get(v.getApprovalRequestId());
            approvals.revise(ar.getId(), new ApprovalDtos.ReviseRequest(title, null, null, "Curriculum revised", ar.getVersion()));
            approvals.submit(ar.getId());
        } else {
            ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, title, dept, null,
                    Map.of("description", "Credits " + totalCredits(id) + ", " + subjects + " subjects"), SUBJECT, id);
            v.setApprovalRequestId(ar.getId());
        }
        v.setStatus("IN_REVIEW");
        versions.save(v);
        audit.record("curriculum.submit", SUBJECT, id, title);
        return detailOf(ctx, v);
    }

    /** Effect of the CURRICULUM approval route. */
    void onDecision(UUID id, String outcome) {
        CurriculumVersion v = versions.findForUpdate(id).orElse(null);
        if (v == null) return;
        switch (outcome) {
            case "APPROVED" -> {
                v.setStatus("APPROVED");
                v.setApprovedAt(Instant.now());
            }
            case "RETURNED" -> v.setStatus("RETURNED");
            case "REJECTED" -> v.setStatus("REJECTED");
            case "CANCELLED" -> v.setStatus("DRAFT");
            default -> {
                return;
            }
        }
        versions.save(v);
        if (v.getCreatedBy() != null) {
            notifications.notify(v.getCreatedBy(), "curriculum", "Curriculum " + outcome.toLowerCase() + ": " + v.getTitle(),
                    null, "/curricula/" + id);
        }
    }

    /** Maps a batch to an approved version. The previous mapping is closed, never overwritten. */
    public VersionDetail mapBatch(UUID id, MapBatchInput in) {
        AuthContext ctx = currentUser.get();
        CurriculumVersion v = get(id);
        UUID dept = departmentOfProgram(v.getProgramId());
        if (!ctx.hasCollegeWide("curriculum.approve") && !ctx.hasInDepartment("registration.manage", dept) && !ctx.hasCollegeWide("college.manage")) {
            throw ApiException.forbidden("Only academic administration can map batches to a curriculum");
        }
        if (!"APPROVED".equals(v.getStatus())) throw ApiException.rule("not_approved", "Only an approved curriculum can be mapped to a batch");
        UUID batchProgram = jdbc.queryForList("select program_id from batches where id = ?", UUID.class, in.batchId()).stream()
                .findFirst().orElseThrow(() -> ApiException.notFound("Batch"));
        if (!batchProgram.equals(v.getProgramId())) throw ApiException.badRequest("program_mismatch", "The batch belongs to another program");
        jdbc.query("select id from batches where id = ? for update", rs -> {
        }, in.batchId());
        List<UUID> current = jdbc.queryForList("select curriculum_version_id from batch_curricula where batch_id = ? and to_date is null",
                UUID.class, in.batchId());
        if (current.contains(id)) throw ApiException.conflict("already_mapped", "The batch already follows this version");
        LocalDate today = LocalDate.now(props.zone());
        if (!current.isEmpty()) {
            Integer registered = jdbc.queryForObject("""
                    select count(*) from subject_registrations r join students s on s.id = r.student_id
                    where s.batch_id = ? and r.status in ('SUBMITTED','APPROVED')
                    """, Integer.class, in.batchId());
            if ((registered != null && registered > 0) && (in.reason() == null || in.reason().isBlank())) {
                throw ApiException.badRequest("reason_required", "This batch already has registrations; give a reason for changing its curriculum");
            }
            jdbc.update("update batch_curricula set to_date = ? where batch_id = ? and to_date is null", today, in.batchId());
        }
        jdbc.update("""
                insert into batch_curricula (id, batch_id, curriculum_version_id, from_date, reason, mapped_by, created_at)
                values (?,?,?,?,?,?, now())
                """, UUID.randomUUID(), in.batchId(), id, today, blankToNull(in.reason()), ctx.userId());
        audit.record("curriculum.map_batch", SUBJECT, id, "Batch " + lookups.batches(List.of(in.batchId())).get(in.batchId()));
        return detailOf(ctx, v);
    }

    public VersionDetail retire(UUID id) {
        AuthContext ctx = currentUser.get();
        CurriculumVersion v = versions.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Curriculum"));
        if (!ctx.hasCollegeWide("curriculum.approve")) throw ApiException.forbidden("Only the approving authority can retire a curriculum");
        if (!"APPROVED".equals(v.getStatus())) throw ApiException.rule("not_approved", "Only approved versions can be retired");
        Integer mapped = jdbc.queryForObject("select count(*) from batch_curricula where curriculum_version_id = ? and to_date is null", Integer.class, id);
        if (mapped != null && mapped > 0) throw ApiException.rule("in_use", "Batches still follow this version; it stays in force for them");
        v.setStatus("RETIRED");
        versions.save(v);
        audit.record("curriculum.retire", SUBJECT, id, v.getTitle());
        return detailOf(ctx, v);
    }

    /** The approved curriculum a batch follows, if any. */
    @Transactional(readOnly = true)
    public UUID versionForBatch(UUID batchId) {
        return jdbc.queryForList("select curriculum_version_id from batch_curricula where batch_id = ? and to_date is null",
                UUID.class, batchId).stream().findFirst().orElse(null);
    }

    // ================================================================== lesson plans

    @Transactional(readOnly = true)
    public LessonPlanProgress lessonPlan(UUID offeringId) {
        AuthContext ctx = currentUser.get();
        OfferingAccess.OfferingInfo o = offerings.find(offeringId).orElseThrow(() -> ApiException.notFound("Class"));
        boolean edit = offerings.canManage(ctx, o, "timetable.manage");
        if (!edit && !ctx.hasInDepartment("curriculum.view", o.departmentId())) {
            boolean student = offerings.studentIdOf(ctx.userId()).map(s -> offerings.enrolled(s, o, LocalDate.now(props.zone()))).orElse(false);
            if (!student) throw ApiException.notFound("Class");
        }
        List<LessonPlanView> items = lessons.findByOfferingIdOrderByUnitNoAscPlannedDateAscCreatedAtAsc(offeringId).stream().map(CurriculumService::view).toList();
        int done = (int) items.stream().filter(i -> "DONE".equals(i.status())).count();
        int counted = (int) items.stream().filter(i -> !"SKIPPED".equals(i.status())).count();
        return new LessonPlanProgress(offeringId, lookups.offerings(List.of(offeringId)).get(offeringId), counted, done,
                counted == 0 ? 0 : Math.round(done * 1000.0 / counted) / 10.0, items, edit);
    }

    public LessonPlanView saveLesson(UUID id, LessonPlanInput in) {
        AuthContext ctx = currentUser.get();
        OfferingAccess.OfferingInfo o = offerings.find(in.offeringId()).orElseThrow(() -> ApiException.notFound("Class"));
        if (!offerings.canManage(ctx, o, "timetable.manage")) throw ApiException.forbidden("Only the class teacher or HOD can edit the lesson plan");
        LessonPlan p = id == null ? new LessonPlan() : lessons.findById(id).orElseThrow(() -> ApiException.notFound("Lesson"));
        if (id != null && !p.getOfferingId().equals(in.offeringId())) throw ApiException.badRequest("offering_mismatch", "Lesson belongs to another class");
        p.setOfferingId(in.offeringId());
        p.setUnitNo(in.unitNo() == null ? 1 : in.unitNo());
        p.setTopic(in.topic().trim());
        p.setPlannedDate(in.plannedDate());
        p.setHours(in.hours() == null ? BigDecimal.ONE : in.hours());
        p.setOutcomeCodes(blankToNull(in.outcomeCodes()));
        p.setNotes(blankToNull(in.notes()));
        if (id == null) p.setCreatedBy(ctx.userId());
        p = lessons.save(p);
        return view(p);
    }

    public LessonPlanView completeLesson(UUID id, CompleteInput in) {
        AuthContext ctx = currentUser.get();
        LessonPlan p = lessons.findById(id).orElseThrow(() -> ApiException.notFound("Lesson"));
        OfferingAccess.OfferingInfo o = offerings.find(p.getOfferingId()).orElseThrow();
        if (!offerings.canManage(ctx, o, "timetable.manage")) throw ApiException.forbidden("Only the class teacher or HOD can update the lesson plan");
        p.setStatus(in.status());
        p.setCompletedOn("DONE".equals(in.status()) ? (in.completedOn() == null ? LocalDate.now(props.zone()) : in.completedOn()) : null);
        if (in.notes() != null) p.setNotes(blankToNull(in.notes()));
        return view(lessons.save(p));
    }

    public void deleteLesson(UUID id) {
        AuthContext ctx = currentUser.get();
        LessonPlan p = lessons.findById(id).orElseThrow(() -> ApiException.notFound("Lesson"));
        OfferingAccess.OfferingInfo o = offerings.find(p.getOfferingId()).orElseThrow();
        if (!offerings.canManage(ctx, o, "timetable.manage")) throw ApiException.forbidden("Only the class teacher or HOD can edit the lesson plan");
        if ("DONE".equals(p.getStatus())) throw ApiException.rule("completed", "Completed lessons stay in the record");
        lessons.delete(p);
    }

    // ================================================================== helpers

    private VersionDetail detailOf(AuthContext ctx, CurriculumVersion v) {
        Map<UUID, CurriculumSubjectView> subjects = new LinkedHashMap<>();
        jdbc.query("""
                select cs.id, cs.subject_id, s.code, s.name, cs.term_no, cs.category, cs.credits, cs.elective_group
                from curriculum_subjects cs join subjects s on s.id = cs.subject_id
                where cs.curriculum_version_id = ? order by cs.term_no, cs.category, s.code
                """, rs -> {
            UUID csId = (UUID) rs.getObject(1);
            subjects.put(csId, new CurriculumSubjectView(csId, (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getInt(5),
                    rs.getString(6), rs.getBigDecimal(7), rs.getString(8), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
        }, v.getId());
        jdbc.query("""
                select p.curriculum_subject_id, p.prerequisite_subject_id, s.code from curriculum_prerequisites p
                join subjects s on s.id = p.prerequisite_subject_id join curriculum_subjects cs on cs.id = p.curriculum_subject_id
                where cs.curriculum_version_id = ?
                """, rs -> {
            CurriculumSubjectView cs = subjects.get((UUID) rs.getObject(1));
            if (cs != null) {
                cs.prerequisiteIds().add((UUID) rs.getObject(2));
                cs.prerequisiteCodes().add(rs.getString(3));
            }
        }, v.getId());
        jdbc.query("""
                select o.curriculum_subject_id, o.code, o.description from course_outcomes o
                join curriculum_subjects cs on cs.id = o.curriculum_subject_id where cs.curriculum_version_id = ? order by o.code
                """, rs -> {
            CurriculumSubjectView cs = subjects.get((UUID) rs.getObject(1));
            if (cs != null) cs.outcomes().add(new OutcomeView(rs.getString(2), rs.getString(3)));
        }, v.getId());
        List<BatchMapping> batches = jdbc.query("""
                select bc.batch_id, p.code || ' ' || b.name, bc.from_date, bc.to_date, bc.reason from batch_curricula bc
                join batches b on b.id = bc.batch_id join programs p on p.id = b.program_id
                where bc.curriculum_version_id = ? order by bc.from_date desc
                """, (rs, i) -> new BatchMapping((UUID) rs.getObject(1), rs.getString(2), rs.getDate(3).toLocalDate(),
                rs.getDate(4) == null ? null : rs.getDate(4).toLocalDate(), rs.getString(5)), v.getId());
        UUID dept = departmentOfProgram(v.getProgramId());
        List<String> actions = new ArrayList<>();
        boolean propose = ctx.hasInDepartment("curriculum.propose", dept) || ctx.hasCollegeWide("college.manage");
        if (v.isEditable() && propose) actions.addAll(List.of("EDIT", "SUBMIT"));
        if ("APPROVED".equals(v.getStatus())) {
            if (ctx.hasCollegeWide("curriculum.approve") || ctx.hasInDepartment("registration.manage", dept) || ctx.hasCollegeWide("college.manage")) actions.add("MAP_BATCH");
            if (ctx.hasCollegeWide("curriculum.approve")) actions.add("RETIRE");
        }
        if (propose && !v.isEditable()) actions.add("NEW_VERSION");
        return new VersionDetail(summary(v), v.getMinCredits(), v.getNotes(), v.getBasedOnId(), v.getApprovalRequestId(),
                List.copyOf(subjects.values()), batches, actions);
    }

    private VersionSummary summary(CurriculumVersion v) {
        Map<String, Object> agg = jdbc.queryForMap("""
                select coalesce(sum(credits) filter (where category <> 'ELECTIVE'), 0) core,
                       count(*) subjects,
                       (select count(*) from batch_curricula where curriculum_version_id = ? and to_date is null) batches
                from curriculum_subjects where curriculum_version_id = ?
                """, v.getId(), v.getId());
        BigDecimal credits = ((BigDecimal) agg.get("core")).add(electiveCredits(v.getId()));
        return new VersionSummary(v.getId(), v.getProgramId(), programCode(v.getProgramId()), v.getVersionNo(), v.getTitle(),
                v.getStatus(), v.getEffectiveFromYear(), credits, ((Number) agg.get("subjects")).intValue(),
                ((Number) agg.get("batches")).intValue(), v.getApprovedAt(), v.getVersion());
    }

    /** Elective groups count once (students pick one subject per group): the largest credit value of each group. */
    private BigDecimal electiveCredits(UUID versionId) {
        BigDecimal v = jdbc.queryForObject("""
                select coalesce(sum(m), 0) from (select max(credits) m from curriculum_subjects
                where curriculum_version_id = ? and category = 'ELECTIVE' group by term_no, elective_group) g
                """, BigDecimal.class, versionId);
        return v == null ? BigDecimal.ZERO : v;
    }

    BigDecimal totalCredits(UUID versionId) {
        BigDecimal core = jdbc.queryForObject("select coalesce(sum(credits), 0) from curriculum_subjects where curriculum_version_id = ? and category <> 'ELECTIVE'",
                BigDecimal.class, versionId);
        return (core == null ? BigDecimal.ZERO : core).add(electiveCredits(versionId));
    }

    private void copySubjects(UUID from, UUID to) {
        Map<UUID, UUID> ids = new HashMap<>();
        jdbc.query("select id from curriculum_subjects where curriculum_version_id = ?", rs -> {
            ids.put((UUID) rs.getObject(1), UUID.randomUUID());
        }, from);
        ids.forEach((oldId, newId) -> jdbc.update("""
                insert into curriculum_subjects (id, curriculum_version_id, subject_id, term_no, category, credits, elective_group, created_at)
                select ?, ?, subject_id, term_no, category, credits, elective_group, now() from curriculum_subjects where id = ?
                """, newId, to, oldId));
        ids.forEach((oldId, newId) -> {
            jdbc.update("insert into curriculum_prerequisites (curriculum_subject_id, prerequisite_subject_id) select ?, prerequisite_subject_id from curriculum_prerequisites where curriculum_subject_id = ?",
                    newId, oldId);
            jdbc.update("insert into course_outcomes (id, curriculum_subject_id, code, description, created_at) select gen_random_uuid(), ?, code, description, now() from course_outcomes where curriculum_subject_id = ?",
                    newId, oldId);
        });
    }

    private CurriculumVersion get(UUID id) {
        return versions.findById(id).orElseThrow(() -> ApiException.notFound("Curriculum"));
    }

    private CurriculumVersion lockEditable(UUID id) {
        CurriculumVersion v = versions.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Curriculum"));
        if (!v.isEditable()) {
            throw ApiException.rule("not_editable", "A curriculum under review or approved cannot be changed; start a new version instead");
        }
        return v;
    }

    private AuthContext requireView() {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("curriculum.view") && !ctx.has("curriculum.propose") && !ctx.has("curriculum.approve") && !ctx.has("registration.manage")) {
            throw ApiException.forbidden("Not allowed");
        }
        return ctx;
    }

    private AuthContext requirePropose(UUID dept) {
        AuthContext ctx = currentUser.get();
        if (!ctx.hasInDepartment("curriculum.propose", dept) && !ctx.hasCollegeWide("college.manage")) {
            throw ApiException.forbidden("Only the program's department can propose curriculum changes");
        }
        return ctx;
    }

    UUID departmentOfProgram(UUID programId) {
        return jdbc.queryForList("select department_id from programs where id = ?", UUID.class, programId).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Program"));
    }

    private String programCode(UUID programId) {
        return jdbc.queryForList("select code from programs where id = ?", String.class, programId).stream().findFirst().orElse("?");
    }

    private static LessonPlanView view(LessonPlan p) {
        return new LessonPlanView(p.getId(), p.getOfferingId(), p.getUnitNo(), p.getTopic(), p.getPlannedDate(), p.getHours(),
                p.getOutcomeCodes(), p.getStatus(), p.getCompletedOn(), p.getNotes(), p.getVersion());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
