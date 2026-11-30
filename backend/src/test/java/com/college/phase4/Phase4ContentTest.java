package com.college.phase4;

import com.college.content.PostService;
import com.college.phase3.Phase3Support;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Circulars (review → publish → audience → acknowledgment → revision) and achievements (verify, then publish). */
class Phase4ContentTest extends Phase3Support {

    @Autowired
    PostService posts;

    private Map<String, Object> post(String title, List<Map<String, Object>> audiences) {
        Map<String, Object> m = new HashMap<>();
        m.put("kind", "CIRCULAR");
        m.put("title", title);
        m.put("body", "Body of " + title);
        m.put("requiresAck", true);
        m.put("isPublic", false);
        m.put("audiences", audiences);
        return m;
    }

    private UUID studentUser(String login) {
        return user(login);
    }

    private UUID studentDept(String login) {
        return jdbc.queryForObject("""
                select p.department_id from students s join programs p on p.id = s.program_id where s.email = ?
                """, UUID.class, login + "@college.example");
    }

    private UUID otherDepartmentStaff(UUID dept) {
        return jdbc.queryForObject("""
                select s.user_id from staff s join users u on u.id = s.user_id
                where s.department_id <> ? and s.status = 'ACTIVE' and u.status = 'ACTIVE' order by u.email limit 1
                """, UUID.class, dept);
    }

    @Test
    void circularIsReviewedPublishedToItsAudienceAcknowledgedAndRevised() throws Exception {
        UUID dept = studentDept("tanvi.joshi");
        String deptCode = jdbc.queryForObject("select code from departments where id = ?", String.class, dept);
        UUID author = newUser("FACULTY", deptCode);
        UUID reader = studentUser("tanvi.joshi");
        UUID outsider = otherDepartmentStaff(dept);
        String title = "Lab safety " + UUID.randomUUID();

        JsonNode created = body(postAs(author, "/api/v1/posts", post(title, List.of(Map.of("audience", "DEPARTMENT", "departmentId", dept.toString()))))
                .andExpect(status().isCreated()));
        String id = created.get("summary").get("id").asString();
        assertThat(created.get("summary").get("status").asString()).isEqualTo("DRAFT");
        assertThat(created.get("summary").get("departmentId").asString()).isEqualTo(dept.toString());

        // Not visible to readers before publication.
        getAs(reader, "/api/v1/posts/{id}", id).andExpect(status().isNotFound());

        JsonNode submitted = body(postAs(author, "/api/v1/posts/{id}/submit", Map.of(), id).andExpect(status().isOk()));
        assertThat(submitted.get("summary").get("status").asString()).isEqualTo("IN_REVIEW");
        approveFully(submitted.get("approvalRequestId").asString());

        JsonNode live = body(getAs(author, "/api/v1/posts/{id}", id));
        assertThat(live.get("summary").get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(live.get("summary").get("state").asString()).isEqualTo("LIVE");
        assertThat(live.get("summary").get("referenceNo").asString()).startsWith("CIR-");

        // Audience enforcement: the department's student sees it, staff of another department do not.
        JsonNode feed = body(getAs(reader, "/api/v1/posts"));
        assertThat(feed.findValuesAsString("id")).contains(id);
        JsonNode asReader = body(getAs(reader, "/api/v1/posts/{id}", id));
        assertThat(asReader.get("canAcknowledge").asBoolean()).isTrue();
        assertThat(asReader.get("versions").size()).isZero();
        getAs(outsider, "/api/v1/posts/{id}", id).andExpect(status().isNotFound());
        assertThat(body(getAs(outsider, "/api/v1/posts")).findValuesAsString("id")).doesNotContain(id);
        postAs(outsider, "/api/v1/posts/{id}/acknowledge", Map.of(), id).andExpect(status().isNotFound());

        // Readers were notified once, and acknowledgment records the version.
        Integer notified = jdbc.queryForObject("select count(*) from notifications where user_id = ? and link = ?", Integer.class, reader, "/posts/" + id);
        assertThat(notified).isEqualTo(1);
        postAs(reader, "/api/v1/posts/{id}/acknowledge", Map.of(), id).andExpect(status().isOk());
        postAs(reader, "/api/v1/posts/{id}/acknowledge", Map.of(), id).andExpect(status().isOk());
        JsonNode report = body(getAs(author, "/api/v1/posts/{id}/acknowledgments", id));
        assertThat(report.get("acknowledged").asInt()).isEqualTo(1);
        assertThat(report.get("audienceSize").asInt()).isGreaterThan(1);
        getAs(reader, "/api/v1/posts/{id}/acknowledgments", id).andExpect(status().isForbidden());

        // Revising a published circular needs a change note and a new review; the published text stays live meanwhile.
        Map<String, Object> revised = post(title + " (amended)", List.of(Map.of("audience", "DEPARTMENT", "departmentId", dept.toString())));
        revised.put("version", live.get("version").asLong());
        putAs(author, "/api/v1/posts/{id}", revised, id).andExpect(status().isBadRequest());
        revised.put("changeNote", "Corrected lab hours");
        JsonNode draft = body(putAs(author, "/api/v1/posts/{id}", revised, id).andExpect(status().isOk()));
        assertThat(draft.get("summary").get("currentVersion").asInt()).isEqualTo(2);
        assertThat(draft.get("draft").get("title").asString()).endsWith("(amended)");
        assertThat(body(getAs(reader, "/api/v1/posts/{id}", id)).get("title").asString()).isEqualTo(title);

        JsonNode resubmitted = body(postAs(author, "/api/v1/posts/{id}/submit", Map.of(), id).andExpect(status().isOk()));
        approveFully(resubmitted.get("approvalRequestId").asString());
        JsonNode v2 = body(getAs(reader, "/api/v1/posts/{id}", id));
        assertThat(v2.get("title").asString()).endsWith("(amended)");
        assertThat(v2.get("shownVersion").asInt()).isEqualTo(2);
        assertThat(v2.get("canAcknowledge").asBoolean()).as("a new version needs a new acknowledgment").isTrue();

        // A publisher withdraws it; readers lose access.
        postAs(user("publisher"), "/api/v1/posts/{id}/withdraw", Map.of("reason", "Superseded"), id).andExpect(status().isOk());
        getAs(reader, "/api/v1/posts/{id}", id).andExpect(status().isNotFound());
        postAs(author, "/api/v1/posts/{id}/withdraw", Map.of("reason", "x"), id).andExpect(status().isForbidden());
    }

    @Test
    void scheduledPostsStayHiddenUntilTheirTimeAndPublicPostsReachTheSite() throws Exception {
        UUID author = newUser("FACULTY", "CSE");
        String title = "Open day " + UUID.randomUUID();
        Map<String, Object> in = post(title, List.of(Map.of("audience", "ALL")));
        in.put("kind", "NEWS");
        in.put("requiresAck", false);
        in.put("isPublic", true);
        in.put("publishAt", Instant.now().plus(2, ChronoUnit.DAYS).toString());
        String id = body(postAs(author, "/api/v1/posts", in).andExpect(status().isCreated())).get("summary").get("id").asString();
        JsonNode submitted = body(postAs(author, "/api/v1/posts/{id}/submit", Map.of(), id));
        approveFully(submitted.get("approvalRequestId").asString());

        UUID reader = user("tanvi.joshi");
        assertThat(body(getAs(author, "/api/v1/posts/{id}", id)).get("summary").get("state").asString()).isEqualTo("SCHEDULED");
        getAs(reader, "/api/v1/posts/{id}", id).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/posts/{id}", id)).andExpect(status().isNotFound());

        // The publish time arrives: visible, announced once, and on the public site without signing in.
        jdbc.update("update post_versions set publish_at = now() - interval '1 minute' where post_id = ?::uuid", id);
        posts.notifyDue();
        posts.notifyDue();
        getAs(reader, "/api/v1/posts/{id}", id).andExpect(status().isOk());
        Integer notified = jdbc.queryForObject("select count(*) from notifications where user_id = ? and link = ?", Integer.class, reader, "/posts/" + id);
        assertThat(notified).isEqualTo(1);
        JsonNode pub = body(mvc.perform(get("/api/v1/public/posts/{id}", id)).andExpect(status().isOk()));
        assertThat(pub.get("referenceNo").asString()).startsWith("NEWS-");

        // Expired posts disappear.
        jdbc.update("update post_versions set expires_at = now() - interval '1 second' where post_id = ?::uuid", id);
        getAs(reader, "/api/v1/posts/{id}", id).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/public/posts/{id}", id)).andExpect(status().isNotFound());
    }

    @Test
    void postInputIsValidated() throws Exception {
        UUID author = newUser("FACULTY", "CSE");
        Map<String, Object> bad = post("Bad " + UUID.randomUUID(), List.of(Map.of("audience", "ROLE", "roleCode", "NO_SUCH_ROLE")));
        postAs(author, "/api/v1/posts", bad).andExpect(status().isBadRequest());
        Map<String, Object> dates = post("Dates " + UUID.randomUUID(), List.of(Map.of("audience", "ALL")));
        dates.put("publishAt", Instant.now().plus(2, ChronoUnit.DAYS).toString());
        dates.put("expiresAt", Instant.now().plus(1, ChronoUnit.DAYS).toString());
        postAs(author, "/api/v1/posts", dates).andExpect(status().isBadRequest());
        UUID student = user("tanvi.joshi");
        postAs(student, "/api/v1/posts", post("Student " + UUID.randomUUID(), List.of(Map.of("audience", "ALL")))).andExpect(status().isForbidden());
        // Another faculty member cannot edit or submit the author's draft.
        String id = body(postAs(author, "/api/v1/posts", post("Mine " + UUID.randomUUID(), List.of(Map.of("audience", "STAFF")))))
                .get("summary").get("id").asString();
        postAs(newUser("FACULTY", "CSE"), "/api/v1/posts/{id}/submit", Map.of(), id).andExpect(status().isForbidden());
    }

    @Test
    void achievementEvidenceIsVerifiedSeparatelyFromPublication() throws Exception {
        UUID owner = newUser("FACULTY", "CSE");
        UUID hod = newUser("HOD", "CSE");
        UUID otherHod = newUser("HOD", "ECE");
        Map<String, Object> in = new HashMap<>(Map.of("category", "CERTIFICATION", "title", "Cloud architect " + UUID.randomUUID(),
                "issuer", "Example Certification Board", "achievedOn", LocalDate.now().minusDays(10).toString()));
        JsonNode a = body(postAs(owner, "/api/v1/achievements", in).andExpect(status().isCreated()));
        String id = a.get("id").asString();
        assertThat(a.get("ownerKind").asString()).isEqualTo("STAFF");

        // Evidence is required before verification.
        postAs(owner, "/api/v1/achievements/{id}/submit", Map.of(), id).andExpect(status().isUnprocessableContent());
        in.put("evidenceUrl", "https://certs.example.org/verify/123");
        in.put("version", a.get("version").asLong());
        putAs(owner, "/api/v1/achievements/{id}", in, id).andExpect(status().isOk());
        postAs(owner, "/api/v1/achievements/{id}/submit", Map.of(), id).andExpect(status().isOk());

        // Owner cannot verify their own; another department's HOD cannot either; a note is needed to return.
        postAs(owner, "/api/v1/achievements/{id}/verification", Map.of("action", "VERIFY"), id).andExpect(status().isForbidden());
        postAs(otherHod, "/api/v1/achievements/{id}/verification", Map.of("action", "VERIFY"), id).andExpect(status().isForbidden());
        postAs(hod, "/api/v1/achievements/{id}/verification", Map.of("action", "RETURN"), id).andExpect(status().isBadRequest());
        assertThat(body(getAs(hod, "/api/v1/achievements/review")).findValuesAsString("id")).contains(id);
        JsonNode verified = body(postAs(hod, "/api/v1/achievements/{id}/verification", Map.of("action", "VERIFY"), id).andExpect(status().isOk()));
        assertThat(verified.get("verificationStatus").asString()).isEqualTo("VERIFIED");
        assertThat(verified.get("publicationStatus").asString()).isEqualTo("NONE");

        // Verified records are locked; evidence stays private to owner and verifiers.
        in.put("version", verified.get("version").asLong());
        putAs(owner, "/api/v1/achievements/{id}", in, id).andExpect(status().isUnprocessableContent());
        UUID colleague = user("anita.rao");
        JsonNode seen = body(getAs(colleague, "/api/v1/achievements/{id}", id).andExpect(status().isOk()));
        assertThat(seen.get("evidenceUrl").isNull()).isTrue();
        getAs(user("tanvi.joshi"), "/api/v1/achievements/{id}", id).andExpect(status().isNotFound());

        // Publication is a separate approval.
        JsonNode proposed = body(postAs(owner, "/api/v1/achievements/{id}/publication", Map.of("publishPublic", true), id).andExpect(status().isOk()));
        assertThat(proposed.get("publicationStatus").asString()).isEqualTo("IN_REVIEW");
        approveFully(proposed.get("approvalRequestId").asString());
        JsonNode published = body(getAs(owner, "/api/v1/achievements/{id}", id));
        assertThat(published.get("publicationStatus").asString()).isEqualTo("PUBLISHED");
        getAs(user("tanvi.joshi"), "/api/v1/achievements/{id}", id).andExpect(status().isOk());
        JsonNode pub = body(mvc.perform(get("/api/v1/public/achievements")).andExpect(status().isOk()));
        assertThat(pub.findValuesAsString("id")).contains(id);

        postAs(owner, "/api/v1/achievements/{id}/publication/withdraw", Map.of(), id).andExpect(status().isOk());
        assertThat(body(mvc.perform(get("/api/v1/public/achievements"))).findValuesAsString("id")).doesNotContain(id);
    }
}
