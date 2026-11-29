package com.college.phase3;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3 academics: curriculum versions, registration, learning materials, exams and results. */
class Phase3AcademicTest extends Phase3Support {

    // ------------------------------------------------------------------ curriculum

    @Test
    void curriculumProposalIsReviewedApprovedAndThenImmutable() throws Exception {
        UUID hod = user("hod.cse");
        UUID program = jdbc.queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
        postAs(user("hod.ece"), "/api/v1/curricula", Map.of("programId", program.toString(), "title", "x")).andExpect(status().isForbidden());
        JsonNode v = body(postAs(hod, "/api/v1/curricula", Map.of("programId", program.toString(), "title", "Test curriculum " + UUID.randomUUID(),
                "minCredits", 8)).andExpect(status().isCreated()));
        String id = v.get("summary").get("id").asString();
        UUID cs101 = jdbc.queryForObject("select id from subjects where code = 'CS101'", UUID.class);
        UUID cs201 = jdbc.queryForObject("select id from subjects where code = 'CS201'", UUID.class);
        postAs(hod, "/api/v1/curricula/{id}/subjects", Map.of("subjectId", cs101.toString(), "termNo", 1, "category", "CORE", "credits", 4), id)
                .andExpect(status().isOk());
        // A prerequisite must come from an earlier semester.
        postAs(hod, "/api/v1/curricula/{id}/subjects", Map.of("subjectId", cs201.toString(), "termNo", 1, "category", "CORE", "credits", 4,
                "prerequisiteIds", List.of(cs101.toString())), id).andExpect(status().isUnprocessableContent());
        JsonNode withPre = body(postAs(hod, "/api/v1/curricula/{id}/subjects", Map.of("subjectId", cs201.toString(), "termNo", 2, "category", "CORE",
                "credits", 4, "prerequisiteIds", List.of(cs101.toString()), "outcomes", List.of(Map.of("code", "co1", "description", "Use stacks"))), id)
                .andExpect(status().isOk()));
        assertThat(withPre.get("summary").get("totalCredits").asDouble()).isEqualTo(8.0);
        assertThat(withPre.toString()).contains("\"prerequisiteCodes\":[\"CS101\"]").contains("CO1");

        JsonNode submitted = body(postAs(hod, "/api/v1/curricula/{id}/submit", null, id).andExpect(status().isOk()));
        assertThat(submitted.get("summary").get("status").asString()).isEqualTo("IN_REVIEW");
        postAs(hod, "/api/v1/curricula/{id}/subjects", Map.of("subjectId", cs101.toString(), "termNo", 3, "category", "CORE", "credits", 4), id)
                .andExpect(status().isUnprocessableContent());
        approveFully(submitted.get("approvalRequestId").asString());
        JsonNode approved = body(getAs(hod, "/api/v1/curricula/{id}", id));
        assertThat(approved.get("summary").get("status").asString()).isEqualTo("APPROVED");

        // Mapping a batch needs academic authority; an older CSE batch gets the new version, history is kept.
        UUID olderBatch = jdbc.queryForObject("""
                select b.id from batches b join programs p on p.id = b.program_id where p.code = 'BTECH-CSE' order by b.start_year limit 1
                """, UUID.class);
        postAs(user("anita.rao"), "/api/v1/curricula/{id}/batches", Map.of("batchId", olderBatch.toString()), id).andExpect(status().isForbidden());
        postAs(user("principal"), "/api/v1/curricula/{id}/batches", Map.of("batchId", olderBatch.toString(), "reason", "Test"), id).andExpect(status().isOk());
        postAs(user("principal"), "/api/v1/curricula/{id}/batches", Map.of("batchId", olderBatch.toString(), "reason", "Again"), id)
                .andExpect(status().isConflict());
        postAs(user("principal"), "/api/v1/curricula/{id}/retire", null, id).andExpect(status().isUnprocessableContent());
    }

    // ------------------------------------------------------------------ registration

    @Test
    void studentRegistersWithOneElectivePerGroupAndTheAdviserApproves() throws Exception {
        UUID student = user("tanvi.joshi");
        JsonNode mine = body(getAs(student, "/api/v1/registrations/me").andExpect(status().isOk()));
        assumeTrue(mine.get("window") != null && !mine.get("window").isNull() && mine.get("window").get("open").asBoolean(),
                "No open registration window in the demo calendar");
        List<JsonNode> electives = new ArrayList<>();
        mine.get("subjects").forEach(s -> {
            if ("ELECTIVE".equals(s.get("category").asString())) electives.add(s);
        });
        assertThat(electives).hasSizeGreaterThanOrEqualTo(2);
        // Submitting without choosing the elective group is refused.
        postAs(student, "/api/v1/registrations/me/submit", null).andExpect(status().isUnprocessableContent());
        postAs(student, "/api/v1/registrations/me/subjects", Map.of("subjectId", electives.get(0).get("subjectId").asString())).andExpect(status().isOk());
        JsonNode switched = body(postAs(student, "/api/v1/registrations/me/subjects", Map.of("subjectId", electives.get(1).get("subjectId").asString()))
                .andExpect(status().isOk()));
        long chosen = 0;
        for (JsonNode s : switched.get("subjects")) if ("ELECTIVE".equals(s.get("category").asString()) && "SELECTED".equals(s.get("registrationStatus").asString(""))) chosen++;
        assertThat(chosen).isEqualTo(1);
        JsonNode submitted = body(postAs(student, "/api/v1/registrations/me/submit", null).andExpect(status().isOk()));
        assertThat(submitted.get("overallStatus").asString()).isEqualTo("SUBMITTED");
        postAs(student, "/api/v1/registrations/me/subjects", Map.of("subjectId", electives.get(0).get("subjectId").asString()))
                .andExpect(status().isUnprocessableContent());

        String term = submitted.get("termId").asString();
        UUID sid = studentId("tanvi.joshi");
        postAs(user("vikram.singh"), "/api/v1/registrations/students/{id}/decision", Map.of("termId", term, "action", "APPROVE"), sid)
                .andExpect(status().isForbidden());
        // meera.nair advises section A in the demo data.
        JsonNode approved = body(postAs(user("meera.nair"), "/api/v1/registrations/students/{id}/decision", Map.of("termId", term, "action", "APPROVE"), sid)
                .andExpect(status().isOk()));
        assertThat(approved.get("overallStatus").asString()).isEqualTo("APPROVED");
        // The approved elective becomes that offering's attendance roster.
        String offering = electives.get(1).get("offeringId").asString();
        Integer onRoster = jdbc.queryForObject("select count(*) from subject_registrations where offering_id = ?::uuid and student_id = ? and status = 'APPROVED'",
                Integer.class, offering, sid);
        assertThat(onRoster).isEqualTo(1);
    }

    @Test
    void electiveCapacityHoldsWhenSeatsRunOut() throws Exception {
        UUID a = user("zara.khan");
        UUID b = user("aditya.nair");
        JsonNode mine = body(getAs(a, "/api/v1/registrations/me"));
        assumeTrue(mine.get("window") != null && !mine.get("window").isNull() && mine.get("window").get("open").asBoolean(), "No open window");
        JsonNode elective = null;
        for (JsonNode s : mine.get("subjects")) if ("ELECTIVE".equals(s.get("category").asString())) elective = s;
        assumeTrue(elective != null && !elective.get("offeringId").isNull(), "No elective offering");
        String offering = elective.get("offeringId").asString();
        int taken = jdbc.queryForObject("select count(*) from subject_registrations where offering_id = ?::uuid and status in ('SELECTED','SUBMITTED','APPROVED')",
                Integer.class, offering);
        jdbc.update("update course_offerings set capacity = ? where id = ?::uuid", taken + 1, offering);
        postAs(a, "/api/v1/registrations/me/subjects", Map.of("subjectId", elective.get("subjectId").asString())).andExpect(status().isOk());
        postAs(b, "/api/v1/registrations/me/subjects", Map.of("subjectId", elective.get("subjectId").asString())).andExpect(status().isConflict());
        jdbc.update("update course_offerings set capacity = 6 where id = ?::uuid", offering);
    }

    // ------------------------------------------------------------------ learning materials

    @Test
    void teachersPublishMaterialsAndGradeSubmissionsOnlyForTheirClass() throws Exception {
        UUID teacher = user("anita.rao");
        UUID offering = jdbc.queryForObject("""
                select o.id from course_offerings o join subjects s on s.id = o.subject_id join sections sec on sec.id = o.section_id
                join batches b on b.id = sec.batch_id join terms t on t.id = o.term_id
                where s.code = 'CS101' and sec.name = 'A' and t.status = 'ACTIVE' order by b.start_year desc limit 1
                """, UUID.class);
        UUID enrolled = user("aarav.kumar");     // section A
        UUID otherSection = user("aditya.nair"); // section B
        Map<String, Object> draft = new HashMap<>(Map.of("offeringId", offering.toString(), "title", "Draft notes", "kind", "NOTE", "published", false));
        postAs(user("vikram.singh"), "/api/v1/materials", draft).andExpect(status().isForbidden());
        JsonNode m = body(postAs(teacher, "/api/v1/materials", draft).andExpect(status().isCreated()));
        JsonNode studentView = body(getAs(enrolled, "/api/v1/courses/{id}", offering).andExpect(status().isOk()));
        assertThat(studentView.get("materials").toString()).doesNotContain(m.get("id").asString());
        draft.put("published", true);
        putAs(teacher, "/api/v1/materials/{id}", draft, m.get("id").asString()).andExpect(status().isOk());
        assertThat(body(getAs(enrolled, "/api/v1/courses/{id}", offering)).get("materials").toString()).contains(m.get("id").asString());
        getAs(otherSection, "/api/v1/courses/{id}", offering).andExpect(status().isNotFound());

        JsonNode a = body(postAs(teacher, "/api/v1/assignments", Map.of("offeringId", offering.toString(), "title", "Quiz " + UUID.randomUUID(),
                "dueAt", Instant.now().plus(2, ChronoUnit.DAYS).toString(), "maxMarks", 10)).andExpect(status().isCreated()));
        String aid = a.get("id").asString();
        getAs(enrolled, "/api/v1/assignments/{id}", aid).andExpect(status().isNotFound()); // still a draft
        postAs(teacher, "/api/v1/assignments/{id}/publish", null, aid).andExpect(status().isOk());
        JsonNode sub = body(postAs(enrolled, "/api/v1/assignments/{id}/submission", Map.of("textAnswer", "My answer"), aid).andExpect(status().isOk()));
        postAs(otherSection, "/api/v1/assignments/{id}/submission", Map.of("textAnswer", "x"), aid).andExpect(status().isNotFound());
        postAs(teacher, "/api/v1/submissions/{id}/grade", Map.of("marks", 11, "status", "GRADED"), sub.get("id").asString()).andExpect(status().isBadRequest());
        postAs(teacher, "/api/v1/submissions/{id}/grade", Map.of("marks", 8, "feedback", "Good", "status", "GRADED"), sub.get("id").asString())
                .andExpect(status().isOk());
        postAs(enrolled, "/api/v1/assignments/{id}/submission", Map.of("textAnswer", "changed"), aid).andExpect(status().isUnprocessableContent());
        JsonNode detail = body(getAs(enrolled, "/api/v1/assignments/{id}", aid));
        assertThat(detail.get("mySubmission").get("marks").asDouble()).isEqualTo(8.0);
    }

    // ------------------------------------------------------------------ exams

    @Test
    void publishedResultsAreVisibleOnlyToTheStudentAndPermittedGuardians() throws Exception {
        JsonNode mine = body(getAs(user("aarav.kumar"), "/api/v1/results/me").andExpect(status().isOk()));
        assumeTrue(mine.get("exams").size() > 0, "No published exam in the demo data");
        JsonNode exam = mine.get("exams").get(0);
        assertThat(exam.get("results").size()).isPositive();
        UUID aarav = studentId("aarav.kumar");
        getAs(user("guardian"), "/api/v1/results/students/{id}", aarav).andExpect(status().isOk());
        getAs(user("diya.sharma"), "/api/v1/results/students/{id}", aarav).andExpect(status().isNotFound());
        // A student whose attendance was below the minimum is recorded as not eligible, never silently marked.
        UUID ishaan = studentId("ishaan.patel");
        Integer ne = jdbc.queryForObject("select count(*) from exam_results where student_id = ? and status = 'NOT_ELIGIBLE'", Integer.class, ishaan);
        assertThat(ne).isPositive();
    }

    @Test
    void marksFlowThroughModerationToPublicationAndAreLockedAfterwards() throws Exception {
        UUID officer = user("exams");
        UUID term = activeTerm();
        UUID sectionB = jdbc.queryForObject("""
                select sec.id from sections sec join batches b on b.id = sec.batch_id join programs p on p.id = b.program_id
                where p.code = 'BTECH-CSE' and sec.name = 'B' order by b.start_year desc limit 1
                """, UUID.class);
        JsonNode exam = body(postAs(officer, "/api/v1/exams", Map.of("termId", term.toString(), "name", "Test quiz " + UUID.randomUUID(), "examType", "INTERNAL"))
                .andExpect(status().isCreated()));
        String id = exam.get("summary").get("id").asString();
        postAs(user("anita.rao"), "/api/v1/exams/{id}/papers/generate", Map.of("sectionIds", List.of(sectionB.toString())), id).andExpect(status().isForbidden());
        JsonNode withPapers = body(postAs(officer, "/api/v1/exams/{id}/papers/generate", Map.of("sectionIds", List.of(sectionB.toString()), "maxMarks", 20), id)
                .andExpect(status().isOk()));
        JsonNode papers = withPapers.get("papers");
        assertThat(papers.size()).isPositive();
        int h = 8;
        for (JsonNode p : papers) {
            putAs(officer, "/api/v1/exams/{id}/papers/{p}", Map.of("examDate", LocalDate.now().minusDays(1).toString(), "startTime", String.format("%02d:00", h++),
                    "durationMin", 45, "maxMarks", 20), id, p.get("id").asString()).andExpect(status().isOk());
        }
        // Two papers of the same section at the same time clash.
        if (papers.size() > 1) {
            putAs(officer, "/api/v1/exams/{id}/papers/{p}", Map.of("examDate", LocalDate.now().minusDays(1).toString(), "startTime", "08:15",
                    "durationMin", 45, "maxMarks", 20), id, papers.get(1).get("id").asString()).andExpect(status().isConflict());
        }
        postAs(officer, "/api/v1/exams/{id}/publish", null, id).andExpect(status().isUnprocessableContent()); // allowed to publish, but not a draft
        postAs(officer, "/api/v1/exams/{id}/schedule", null, id).andExpect(status().isOk());
        postAs(officer, "/api/v1/exams/{id}/eligibility/freeze", null, id).andExpect(status().isOk());
        JsonNode exceptions = body(getAs(officer, "/api/v1/exams/{id}/eligibility?exceptionsOnly=true", id));
        if (exceptions.size() > 0) {
            String eid = exceptions.get(0).get("id").asString();
            postAs(officer, "/api/v1/exams/{id}/eligibility/{e}/override", Map.of("eligible", true, "reason", " "), id, eid).andExpect(status().isBadRequest());
            JsonNode o = body(postAs(officer, "/api/v1/exams/{id}/eligibility/{e}/override", Map.of("eligible", true, "reason", "Medical certificate"), id, eid)
                    .andExpect(status().isOk()));
            assertThat(o.get("overridden").asBoolean()).isTrue();
        }
        postAs(officer, "/api/v1/exams/{id}/hall-tickets", null, id).andExpect(status().isOk());
        postAs(officer, "/api/v1/exams/{id}/open-marks", null, id).andExpect(status().isOk());

        String firstPaper = null;
        UUID firstTeacher = null;
        UUID firstStudent = null;
        for (JsonNode p : body(getAs(officer, "/api/v1/exams/{id}", id)).get("papers")) {
            String pid = p.get("id").asString();
            UUID teacher = jdbc.queryForObject("select st.user_id from exam_papers ep join course_offerings o on o.id = ep.offering_id join staff st on st.id = o.staff_id where ep.id = ?::uuid",
                    UUID.class, pid);
            JsonNode sheet = body(getAs(teacher, "/api/v1/marks/papers/{p}", pid).andExpect(status().isOk()));
            List<Map<String, Object>> entries = new ArrayList<>();
            for (JsonNode r : sheet.get("rows")) if (r.get("eligible").asBoolean()) entries.add(Map.of("studentId", r.get("studentId").asString(), "marks", 15));
            if (firstPaper == null && !entries.isEmpty()) {
                firstPaper = pid;
                firstTeacher = teacher;
                firstStudent = UUID.fromString((String) entries.get(0).get("studentId"));
                // Over the maximum is refused; submitting with marks missing is refused; another teacher cannot enter.
                putAs(teacher, "/api/v1/marks/papers/{p}", Map.of("entries", List.of(Map.of("studentId", firstStudent.toString(), "marks", 21))), pid)
                        .andExpect(status().isBadRequest());
                postAs(teacher, "/api/v1/marks/papers/{p}/submit", null, pid).andExpect(status().isUnprocessableContent());
                UUID stranger = teacher.equals(user("vikram.singh")) ? user("meera.nair") : user("vikram.singh");
                putAs(stranger, "/api/v1/marks/papers/{p}", Map.of("entries", entries), pid).andExpect(status().isForbidden());
            }
            if (!entries.isEmpty()) putAs(teacher, "/api/v1/marks/papers/{p}", Map.of("entries", entries), pid).andExpect(status().isOk());
            postAs(teacher, "/api/v1/marks/papers/{p}/submit", null, pid).andExpect(status().isOk());
            postAs(teacher, "/api/v1/marks/papers/{p}/moderate", Map.of("action", "APPROVE"), pid).andExpect(status().isForbidden());
        }
        assumeTrue(firstPaper != null, "No eligible students on the generated papers");
        // Students cannot see anything before publication.
        JsonNode before = body(getAs(user("aditya.nair"), "/api/v1/results/me"));
        assertThat(before.toString()).doesNotContain(id);
        postAs(user("principal"), "/api/v1/exams/{id}/publish", null, id).andExpect(status().isForbidden()); // principal lacks marks.publish
        postAs(officer, "/api/v1/exams/{id}/publish", null, id).andExpect(status().isUnprocessableContent()); // not moderated yet
        UUID hod = user("hod.cse");
        postAs(hod, "/api/v1/marks/papers/{p}/moderate", Map.of("action", "RETURN"), firstPaper).andExpect(status().isBadRequest());
        for (JsonNode p : body(getAs(officer, "/api/v1/exams/{id}", id)).get("papers")) {
            postAs(hod, "/api/v1/marks/papers/{p}/moderate", Map.of("action", "APPROVE", "note", "OK"), p.get("id").asString()).andExpect(status().isOk());
        }
        postAs(officer, "/api/v1/exams/{id}/publish", null, id).andExpect(status().isOk());

        // Published marks are locked; a correction needs approval and adds a new result version.
        putAs(firstTeacher, "/api/v1/marks/papers/{p}", Map.of("entries", List.of(Map.of("studentId", firstStudent.toString(), "marks", 18))), firstPaper)
                .andExpect(status().isUnprocessableContent());
        JsonNode rev = body(postAs(officer, "/api/v1/marks/papers/{p}/revisions", Map.of("studentId", firstStudent.toString(), "newMarks", 18,
                "reason", "Totalling error on page 3"), firstPaper).andExpect(status().isCreated()));
        postAs(officer, "/api/v1/marks/papers/{p}/revisions", Map.of("studentId", firstStudent.toString(), "newMarks", 17, "reason", "dup"), firstPaper)
                .andExpect(status().isConflict());
        Double stillOld = jdbc.queryForObject("select marks from exam_results where paper_id = ?::uuid and student_id = ? and current", Double.class, firstPaper, firstStudent);
        assertThat(stillOld).isEqualTo(15.0);
        approveFully(rev.get("approvalRequestId").asString());
        List<Map<String, Object>> versions = jdbc.queryForList("select result_version, marks, current from exam_results where paper_id = ?::uuid and student_id = ? order by result_version",
                firstPaper, firstStudent);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("current")).isEqualTo(false);
        assertThat(((Number) versions.get(1).get("marks")).doubleValue()).isEqualTo(18.0);
    }

    @Test
    void revaluationIsOpenOnlyWithinTheWindowAndOncePerPaper() throws Exception {
        UUID student = user("kavya.menon");
        JsonNode mine = body(getAs(student, "/api/v1/results/me"));
        JsonNode target = null;
        for (JsonNode e : mine.get("exams")) for (JsonNode r : e.get("results")) if (r.get("canRequestRevaluation").asBoolean()) target = r;
        assumeTrue(target != null, "No result open for revaluation");
        String rid = target.get("id").asString();
        postAs(user("diya.sharma"), "/api/v1/results/{id}/revaluation", Map.of("reason", "x"), rid).andExpect(status().isNotFound());
        JsonNode req = body(postAs(student, "/api/v1/results/{id}/revaluation", Map.of("reason", "Question 4 was not evaluated"), rid).andExpect(status().isCreated()));
        postAs(student, "/api/v1/results/{id}/revaluation", Map.of("reason", "again"), rid).andExpect(status().isConflict());
        JsonNode decided = body(postAs(user("exams"), "/api/v1/revaluations/{id}/decision", Map.of("note", "Rechecked, no change"), req.get("id").asString())
                .andExpect(status().isOk()));
        assertThat(decided.get("status").asString()).isEqualTo("UNCHANGED");
        // Close the window: further requests are refused.
        jdbc.update("update exams set published_at = now() - interval '60 days' where id = (select exam_id from exam_results where id = ?::uuid)", rid);
        UUID other = user("sanya.iyer");
        for (JsonNode e : body(getAs(other, "/api/v1/results/me")).get("exams")) {
            for (JsonNode r : e.get("results")) {
                if (r.get("id").asString().equals(rid)) continue;
                if (List.of("PASS", "FAIL").contains(r.get("status").asString())
                        && jdbc.queryForObject("select exam_id::text from exam_results where id = ?::uuid", String.class, r.get("id").asString())
                        .equals(jdbc.queryForObject("select exam_id::text from exam_results where id = ?::uuid", String.class, rid))) {
                    postAs(other, "/api/v1/results/{id}/revaluation", Map.of("reason", "late"), r.get("id").asString()).andExpect(status().isUnprocessableContent());
                    jdbc.update("update exams set published_at = now() where id = (select exam_id from exam_results where id = ?::uuid)", rid);
                    return;
                }
            }
        }
        jdbc.update("update exams set published_at = now() where id = (select exam_id from exam_results where id = ?::uuid)", rid);
    }
}
