package com.college.quality;

import com.college.files.FileAccessPolicy;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Accreditation evidence (NAAC, NBA, NIRF...): criterion-wise records with attached documents, for quality staff only. */
@Service
@Transactional
public class AccreditationService {

    static final String SUBJECT = "AccreditationEvidence";

    public record EvidenceInput(@NotBlank @Pattern(regexp = "NAAC|NBA|NIRF|ISO|OTHER") String framework,
                                @NotBlank @Size(max = 50) String criterion, @NotBlank @Size(max = 300) String title,
                                @Size(max = 4000) String description, @Size(max = 20) String academicYear, UUID departmentId,
                                @NotBlank @Pattern(regexp = "DRAFT|READY|SUBMITTED") String status, Long version) {
    }

    public record Evidence(UUID id, String framework, String criterion, String title, String description, String academicYear,
                           UUID departmentId, String departmentName, String status, String createdByName, Instant updatedAt,
                           int files, long version) {
    }

    private static final String SELECT = """
            select e.*, d.name dept_name, u.display_name creator,
              (select count(*) from stored_files f where f.linked_entity_type = 'AccreditationEvidence'
                 and f.linked_entity_id = e.id and f.deleted_at is null) files
            from accreditation_evidence e left join departments d on d.id = e.department_id join users u on u.id = e.created_by
            """;

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditService audit;

    public AccreditationService(JdbcTemplate jdbc, CurrentUser currentUser, AuditService audit) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<Evidence> list(String framework, String criterion) {
        currentUser.require("accreditation.manage");
        return jdbc.query(SELECT + " where (cast(? as varchar) is null or e.framework = ?)"
                        + " and (cast(? as varchar) is null or e.criterion ilike ? || '%') order by e.framework, e.criterion, e.title",
                (rs, i) -> map(rs), framework, framework, criterion, criterion);
    }

    public Evidence save(UUID id, EvidenceInput in) {
        AuthContext ctx = currentUser.require("accreditation.manage");
        if (id == null) {
            id = UUID.randomUUID();
            jdbc.update("""
                    insert into accreditation_evidence (id, framework, criterion, title, description, academic_year, department_id, status,
                      created_by, created_at, updated_at) values (?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, in.framework(), in.criterion().trim(), in.title().trim(), blank(in.description()), blank(in.academicYear()),
                    in.departmentId(), in.status(), ctx.userId());
        } else {
            int n = jdbc.update("""
                    update accreditation_evidence set framework = ?, criterion = ?, title = ?, description = ?, academic_year = ?,
                      department_id = ?, status = ?, updated_at = now(), version = version + 1 where id = ? and version = ?
                    """, in.framework(), in.criterion().trim(), in.title().trim(), blank(in.description()), blank(in.academicYear()),
                    in.departmentId(), in.status(), id, in.version() == null ? -1 : in.version());
            if (n == 0) throw ApiException.conflict("stale", "The record was changed by someone else, or does not exist. Reload and try again.");
        }
        audit.record("accreditation.save", SUBJECT, id, in.framework() + " " + in.criterion());
        return jdbc.query(SELECT + " where e.id = ?", (rs, i) -> map(rs), id).get(0);
    }

    boolean exists(UUID id) {
        Integer n = jdbc.queryForObject("select count(*) from accreditation_evidence where id = ?", Integer.class, id);
        return n != null && n > 0;
    }

    private static Evidence map(ResultSet rs) throws SQLException {
        return new Evidence(rs.getObject("id", UUID.class), rs.getString("framework"), rs.getString("criterion"), rs.getString("title"),
                rs.getString("description"), rs.getString("academic_year"), rs.getObject("department_id", UUID.class), rs.getString("dept_name"),
                rs.getString("status"), rs.getString("creator"), rs.getTimestamp("updated_at").toInstant(), rs.getInt("files"), rs.getLong("version"));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Evidence documents: accreditation staff only. */
    @Component
    public static class EvidenceFiles implements FileAccessPolicy {
        private final AccreditationService service;

        public EvidenceFiles(@Lazy AccreditationService service) {
            this.service = service;
        }

        @Override
        public String entityType() {
            return SUBJECT;
        }

        @Override
        public boolean canAttach(AuthContext ctx, UUID id) {
            return ctx.has("accreditation.manage") && service.exists(id);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID id) {
            return ctx.has("accreditation.manage") && service.exists(id);
        }
    }
}
