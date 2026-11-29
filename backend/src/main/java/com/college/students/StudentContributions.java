package com.college.students;

import com.college.files.FileAccessPolicy;
import com.college.identity.service.MeContributor;
import com.college.reporting.SearchProvider;
import com.college.shared.security.AuthContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Profile links, global search and document access for student records. */
@Component
public class StudentContributions implements MeContributor, SearchProvider, FileAccessPolicy {

    private final JdbcTemplate jdbc;
    private final StudentAccess access;
    private final StudentRepository students;

    public StudentContributions(JdbcTemplate jdbc, StudentAccess access, StudentRepository students) {
        this.jdbc = jdbc;
        this.access = access;
        this.students = students;
    }

    @Override
    public void contribute(UUID userId, Map<String, Object> links) {
        jdbc.query("select id, section_id, batch_id from students where user_id = ?", rs -> {
            links.put("studentId", rs.getObject(1));
            links.put("sectionId", rs.getObject(2));
            links.put("batchId", rs.getObject(3));
        }, userId);
        List<Map<String, Object>> children = jdbc.queryForList("""
                select s.id as "studentId", s.full_name as "name", s.roll_no as "rollNo" from guardian_student_links l
                join guardians g on g.id = l.guardian_id join students s on s.id = l.student_id
                where g.user_id = ? and l.active order by s.full_name
                """, userId);
        if (!children.isEmpty()) links.put("children", children);
    }

    @Override
    public List<Hit> search(AuthContext ctx, String like, String raw, int limit) {
        if (!ctx.has("students.view")) return List.of();
        return jdbc.query("""
                select id from students where lower(full_name) like ? escape '!' or lower(roll_no) like ? escape '!'
                   or lower(admission_no) like ? escape '!' order by full_name limit 50
                """, (rs, i) -> (UUID) rs.getObject(1), like, like, like).stream()
                .map(id -> students.findById(id).orElseThrow())
                .filter(s -> access.level(ctx, s) != StudentAccess.Level.NONE)
                .limit(limit)
                .map(s -> new Hit("Students", s.getId().toString(), s.getFullName(), s.getRollNo() + " · " + s.getStatus(), "/students/" + s.getId()))
                .toList();
    }

    @Override
    public String entityType() {
        return "Student";
    }

    @Override
    public boolean canAttach(AuthContext ctx, UUID entityId) {
        return ctx.hasCollegeWide("students.manage") || students.findById(entityId).map(s -> ctx.isUser(s.getUserId())).orElse(false);
    }

    @Override
    public boolean canRead(AuthContext ctx, UUID entityId) {
        return students.findById(entityId).map(s -> {
            StudentAccess.Level l = access.level(ctx, s);
            return l == StudentAccess.Level.SELF || l == StudentAccess.Level.COLLEGE || l == StudentAccess.Level.DEPARTMENT;
        }).orElse(false);
    }
}
