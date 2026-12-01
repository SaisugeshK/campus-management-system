package com.college.phase5;

import com.college.phase3.Phase3Support;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** Helpers for Phase 5 tests: isolated students (the database is shared between runs) and published results. */
public abstract class Phase5Support extends Phase3Support {

    public record NewStudent(UUID studentId, UUID userId) {
    }

    /** An active student with a login, in the same program, batch and section as a demo student. */
    protected NewStudent newStudent(String likeLogin) {
        Map<String, Object> like = jdbc.queryForMap("select program_id, batch_id, section_id from students where email = ?", likeLogin + "@college.example");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID user = seed.user("stu." + suffix, "Test Student " + suffix);
        seed.grant(user, "STUDENT", null);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into students (id, user_id, admission_no, roll_no, full_name, email, program_id, batch_id, section_id, admission_date,
                  status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?, current_date - 300, 'ACTIVE', now(), now())
                """, id, user, "T-ADM-" + suffix, "T-" + suffix, "Test Student " + suffix, "stu." + suffix + "@college.example",
                like.get("program_id"), like.get("batch_id"), like.get("section_id"));
        return new NewStudent(id, user);
    }

    /** A faculty member with a staff record in the department, assigned as the student's adviser. */
    protected UUID newAdviser(UUID studentId, String deptCode) {
        UUID user = newUser("FACULTY", deptCode);
        UUID staff = UUID.randomUUID();
        String suffix = staff.toString().substring(0, 8);
        jdbc.update("""
                insert into staff (id, user_id, employee_no, full_name, email, staff_type, designation, department_id, joining_date, status, created_at, updated_at)
                values (?,?,?,?,?, 'TEACHING', 'Assistant Professor', ?, current_date - 400, 'ACTIVE', now(), now())
                """, staff, user, "T-EMP-" + suffix, "Test Adviser " + suffix, emailOf(user), seed.dept(deptCode));
        jdbc.update("update adviser_assignments set active = false, to_date = current_date where student_id = ? and active", studentId);
        jdbc.update("insert into adviser_assignments (id, student_id, staff_id, from_date, active, created_at) values (?,?,?, current_date, true, now())",
                UUID.randomUUID(), studentId, staff);
        return user;
    }

    /** Attaches a dummy stored file to a record (upload itself is covered elsewhere). */
    protected void attachFile(String entityType, UUID entityId, UUID owner) {
        String key = "test/" + UUID.randomUUID();
        jdbc.update("""
                insert into stored_files (id, original_name, content_type, size_bytes, sha256, storage_key, owner_id, audience, linked_entity_type,
                  linked_entity_id, created_at) values (?, 'protocol.pdf', 'application/pdf', 10, ?, ?, ?, 'LINKED', ?, ?, now())
                """, UUID.randomUUID(), "0".repeat(64), key, owner, entityType, entityId);
    }

    /** Publishes one credit-bearing semester result for the student (a fixture; the real pipeline is tested in Phase 3). */
    protected void publishResult(UUID studentId, String subjectCode, String grade, String gradePoint, boolean passed) {
        UUID term = activeTerm();
        UUID rule = jdbc.queryForObject("select id from grade_rules where active order by version_no desc limit 1", UUID.class);
        UUID subject = jdbc.queryForObject("select id from subjects where code = ?", UUID.class, subjectCode);
        UUID exam = UUID.randomUUID();
        jdbc.update("""
                insert into exams (id, term_id, name, exam_type, grade_rule_id, status, counts_for_credits, created_at, updated_at)
                values (?,?,?, 'SEMESTER', ?, 'PUBLISHED', true, now(), now())
                """, exam, term, "Test semester exam " + exam.toString().substring(0, 6), rule);
        UUID paper = UUID.randomUUID();
        jdbc.update("insert into exam_papers (id, exam_id, subject_id, max_marks, created_at, updated_at) values (?,?,?, 100, now(), now())",
                paper, exam, subject);
        jdbc.update("""
                insert into exam_results (id, exam_id, paper_id, student_id, subject_id, result_version, marks, max_marks, percent, grade, grade_point,
                  credits, passed, status, current, grade_rule_id, published_at, created_at) values (?,?,?,?,?, 1, 80, 100, 80, ?, ?, 4, ?, ?, true, ?, now(), now())
                """, UUID.randomUUID(), exam, paper, studentId, subject, grade, new BigDecimal(gradePoint), passed, passed ? "PASS" : "FAIL", rule);
    }
}
