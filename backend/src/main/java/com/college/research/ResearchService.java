package com.college.research;

import com.college.approvals.ApprovalDtos;
import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.files.FileAccessPolicy;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Research projects, grants, collaborators and publications. Projects that need ethics clearance cannot become
 * active until the RESEARCH_ETHICS route (research committee, then principal) approves the protocol attached to the
 * project. Research records are visible to all staff; protocol files only to the project team and research managers.
 */
@Service
@Transactional
public class ResearchService {

    static final String SUBJECT = "ResearchProject";
    static final String ETHICS = "RESEARCH_ETHICS";

    public record ProjectInput(@NotBlank @Size(max = 300) String title, @Size(max = 8000) String abstractText, UUID departmentId,
                               @Size(max = 200) String fundingAgency, @DecimalMin("0") BigDecimal grantAmount,
                               LocalDate startDate, LocalDate endDate, boolean ethicsRequired, Long version) {
    }

    public record StatusInput(@NotBlank @Pattern(regexp = "PROPOSED|ACTIVE|COMPLETED|CLOSED") String status) {
    }

    public record CollaboratorInput(UUID userId, @Size(max = 200) String externalName, @Size(max = 200) String affiliation,
                                    @NotBlank @Pattern(regexp = "CO_INVESTIGATOR|RESEARCH_SCHOLAR|STUDENT|EXTERNAL") String role) {
    }

    public record Collaborator(UUID id, UUID userId, String name, String affiliation, String role) {
    }

    public record ProjectView(UUID id, String title, String abstractText, UUID piUserId, String piName, UUID departmentId, String departmentName,
                              String fundingAgency, BigDecimal grantAmount, String currency, LocalDate startDate, LocalDate endDate,
                              String status, boolean ethicsRequired, String ethicsStatus, UUID ethicsRequestId, long version,
                              List<Collaborator> collaborators, int publications, boolean canEdit) {
    }

    public record PublicationInput(UUID projectId, @NotBlank @Pattern(regexp = "JOURNAL|CONFERENCE|BOOK|BOOK_CHAPTER|PATENT") String pubType,
                                   @NotBlank @Size(max = 400) String title, @NotBlank @Size(max = 1000) String authors,
                                   @Size(max = 300) String venue, @NotNull @Min(1950) @Max(2100) Integer pubYear,
                                   @Size(max = 200) String doi, @Size(max = 1000) String url, @Size(max = 100) String indexedIn) {
    }

    public record PublicationView(UUID id, UUID projectId, String projectTitle, UUID ownerUserId, String ownerName, String departmentName,
                                  String pubType, String title, String authors, String venue, int pubYear, String doi, String url,
                                  String indexedIn, boolean canEdit) {
    }

    public record SummaryRow(String departmentName, int activeProjects, BigDecimal grantTotal, int journal, int conference, int other) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final ApprovalService approvals;
    private final AuditService audit;
    private final NotificationService notifications;
    private final AppProperties props;

    public ResearchService(JdbcTemplate jdbc, CurrentUser currentUser, @Lazy ApprovalService approvals, AuditService audit,
                           NotificationService notifications, AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.approvals = approvals;
        this.audit = audit;
        this.notifications = notifications;
        this.props = props;
    }

    // ================================================================== projects

    @Transactional(readOnly = true)
    public List<ProjectView> projects(boolean mineOnly, UUID departmentId) {
        AuthContext ctx = requireStaff();
        return jdbc.queryForList("""
                select p.id from research_projects p where (not ? or p.pi_user_id = ? or exists
                  (select 1 from research_collaborators c where c.project_id = p.id and c.user_id = ?))
                  and (cast(? as uuid) is null or p.department_id = ?)
                order by p.updated_at desc limit 300
                """, UUID.class, mineOnly, ctx.userId(), ctx.userId(), departmentId, departmentId).stream().map(id -> view(ctx, id)).toList();
    }

    @Transactional(readOnly = true)
    public ProjectView project(UUID id) {
        return view(requireStaff(), id);
    }

    public ProjectView create(ProjectInput in) {
        AuthContext ctx = currentUser.require("research.submit");
        validateDates(in);
        UUID dept = in.departmentId() != null ? in.departmentId()
                : jdbc.queryForList("select department_id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst()
                .orElse(ctx.grants().stream().map(g -> g.departmentId()).filter(d -> d != null).findFirst().orElse(null));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into research_projects (id, title, abstract, pi_user_id, department_id, funding_agency, grant_amount, currency,
                  start_date, end_date, ethics_required, ethics_status, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?, now(), now())
                """, id, in.title().trim(), blank(in.abstractText()), ctx.userId(), dept, blank(in.fundingAgency()), in.grantAmount(),
                in.grantAmount() == null ? null : props.currency(), in.startDate(), in.endDate(), in.ethicsRequired(),
                in.ethicsRequired() ? "NOT_SUBMITTED" : "NOT_REQUIRED");
        audit.record("research.create", SUBJECT, id, in.title());
        return view(ctx, id);
    }

    public ProjectView update(UUID id, ProjectInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> p = lock(id);
        requireEditor(ctx, p);
        if (in.version() == null || in.version() != ((Number) p.get("version")).longValue()) throw ApiException.conflict("stale", "The project was changed by someone else. Reload and try again.");
        validateDates(in);
        String ethics = (String) p.get("ethics_status");
        boolean lockedEthics = Set.of("PENDING", "APPROVED").contains(ethics);
        if (lockedEthics && in.ethicsRequired() != (Boolean) p.get("ethics_required")) {
            throw ApiException.rule("ethics_locked", "Ethics review is under way or approved; it cannot be switched off or on");
        }
        String newEthics = lockedEthics ? ethics : (in.ethicsRequired() ? ("NOT_REQUIRED".equals(ethics) ? "NOT_SUBMITTED" : ethics) : "NOT_REQUIRED");
        jdbc.update("""
                update research_projects set title = ?, abstract = ?, funding_agency = ?, grant_amount = ?, currency = ?, start_date = ?, end_date = ?,
                  ethics_required = ?, ethics_status = ?, department_id = coalesce(?, department_id), updated_at = now(), version = version + 1 where id = ?
                """, in.title().trim(), blank(in.abstractText()), blank(in.fundingAgency()), in.grantAmount(),
                in.grantAmount() == null ? null : props.currency(), in.startDate(), in.endDate(), in.ethicsRequired(), newEthics, in.departmentId(), id);
        audit.record("research.update", SUBJECT, id, in.title());
        return view(ctx, id);
    }

    /** Projects needing ethics clearance cannot start before it is approved. */
    public ProjectView setStatus(UUID id, StatusInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> p = lock(id);
        requireEditor(ctx, p);
        if ("ACTIVE".equals(in.status()) && Boolean.TRUE.equals(p.get("ethics_required")) && !"APPROVED".equals(p.get("ethics_status"))) {
            throw ApiException.rule("ethics_pending", "Ethics approval is required before the project can start");
        }
        jdbc.update("update research_projects set status = ?, updated_at = now(), version = version + 1 where id = ?", in.status(), id);
        audit.record("research.status", SUBJECT, id, in.status());
        return view(ctx, id);
    }

    public ProjectView addCollaborator(UUID id, CollaboratorInput in) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> p = lock(id);
        requireEditor(ctx, p);
        if (in.userId() == null && (in.externalName() == null || in.externalName().isBlank())) {
            throw ApiException.badRequest("collaborator_required", "Choose a colleague or enter an external collaborator's name");
        }
        if (in.userId() != null && in.userId().equals(p.get("pi_user_id"))) throw ApiException.badRequest("is_pi", "The principal investigator is already on the project");
        try {
            jdbc.update("insert into research_collaborators (id, project_id, user_id, external_name, affiliation, role) values (?,?,?,?,?,?)",
                    UUID.randomUUID(), id, in.userId(), in.userId() == null ? in.externalName().trim() : null, blank(in.affiliation()), in.role());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_collaborator", "That colleague is already on the project");
        }
        audit.record("research.collaborator_add", SUBJECT, id, String.valueOf(in.userId() != null ? in.userId() : in.externalName()));
        return view(ctx, id);
    }

    public ProjectView removeCollaborator(UUID id, UUID collaboratorId) {
        AuthContext ctx = currentUser.get();
        requireEditor(ctx, lock(id));
        if (jdbc.update("delete from research_collaborators where id = ? and project_id = ?", collaboratorId, id) == 0) throw ApiException.notFound("Collaborator");
        audit.record("research.collaborator_remove", SUBJECT, id, collaboratorId.toString());
        return view(ctx, id);
    }

    /** Sends the project for ethics review; the protocol must be attached to the project first. */
    public ProjectView submitEthics(UUID id) {
        AuthContext ctx = currentUser.get();
        Map<String, Object> p = lock(id);
        if (!ctx.isUser((UUID) p.get("pi_user_id"))) throw ApiException.forbidden("Only the principal investigator can submit for ethics review");
        String ethics = (String) p.get("ethics_status");
        if (!Set.of("NOT_SUBMITTED", "RETURNED", "REJECTED").contains(ethics)) throw ApiException.rule("invalid_state", "Ethics review is not needed or already under way");
        Integer files = jdbc.queryForObject("select count(*) from stored_files where linked_entity_type = ? and linked_entity_id = ? and deleted_at is null",
                Integer.class, SUBJECT, id);
        if (files == null || files == 0) throw ApiException.rule("protocol_required", "Attach the research protocol to the project before submitting it for ethics review");
        String title = "Ethics review: " + p.get("title");
        UUID requestId = (UUID) p.get("ethics_request_id");
        if ("RETURNED".equals(ethics) && requestId != null) {
            ApprovalRequest ar = approvals.get(requestId);
            approvals.revise(ar.getId(), new ApprovalDtos.ReviseRequest(title, null, null, "Protocol revised", ar.getVersion()));
            approvals.submit(ar.getId());
        } else {
            requestId = approvals.submitForSubject(ETHICS, title, (UUID) p.get("department_id"), null,
                    Map.of("description", String.valueOf(p.get("abstract") == null ? "" : p.get("abstract"))), SUBJECT, id).getId();
        }
        jdbc.update("""
                update research_projects set ethics_status = 'PENDING', ethics_request_id = ?, updated_at = now(), version = version + 1
                where id = ? and ethics_status = ?
                """, requestId, id, ethics);
        audit.record("research.ethics_submit", SUBJECT, id, title);
        return view(ctx, id);
    }

    void onEthicsDecision(UUID id, String outcome) {
        String status = switch (outcome) {
            case "APPROVED" -> "APPROVED";
            case "RETURNED" -> "RETURNED";
            case "REJECTED" -> "REJECTED";
            case "CANCELLED", "REVOKED" -> "NOT_SUBMITTED";
            default -> null;
        };
        if (status == null) return;
        jdbc.update("update research_projects set ethics_status = ?, updated_at = now(), version = version + 1 where id = ?", status, id);
        jdbc.queryForList("select pi_user_id from research_projects where id = ?", UUID.class, id).forEach(u ->
                notifications.notify(u, "research", "Ethics review " + status.toLowerCase().replace('_', ' '), null, "/research/" + id));
    }

    // ================================================================== publications

    @Transactional(readOnly = true)
    public List<PublicationView> publications(boolean mineOnly, UUID departmentId, Integer year) {
        AuthContext ctx = requireStaff();
        return jdbc.query("""
                select pb.*, u.display_name owner_name, d.name dept_name, rp.title project_title from research_publications pb
                join users u on u.id = pb.owner_user_id left join departments d on d.id = pb.department_id
                left join research_projects rp on rp.id = pb.project_id
                where (not ? or pb.owner_user_id = ?) and (cast(? as uuid) is null or pb.department_id = ?) and (cast(? as int) is null or pb.pub_year = ?)
                order by pb.pub_year desc, pb.title limit 500
                """, (rs, i) -> publication(ctx, rs), mineOnly, ctx.userId(), departmentId, departmentId, year, year);
    }

    public PublicationView addPublication(PublicationInput in) {
        AuthContext ctx = currentUser.require("research.submit");
        if (in.projectId() != null) requireEditorOrMember(ctx, in.projectId());
        UUID dept = jdbc.queryForList("select department_id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into research_publications (id, project_id, owner_user_id, department_id, pub_type, title, authors, venue, pub_year, doi, url,
                      indexed_in, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?, now(), now())
                    """, id, in.projectId(), ctx.userId(), dept, in.pubType(), in.title().trim(), in.authors().trim(), blank(in.venue()),
                    in.pubYear(), blank(in.doi()), blank(in.url()), blank(in.indexedIn()));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("duplicate_doi", "A publication with this DOI is already recorded");
        }
        audit.record("research.publication_add", "ResearchPublication", id, in.title());
        return publications(true, null, null).stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    public void deletePublication(UUID id) {
        AuthContext ctx = currentUser.get();
        UUID owner = jdbc.queryForList("select owner_user_id from research_publications where id = ?", UUID.class, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Publication"));
        if (!ctx.isUser(owner) && !ctx.hasCollegeWide("research.manage")) throw ApiException.forbidden("Only the owner can remove it");
        jdbc.update("delete from research_publications where id = ?", id);
        audit.record("research.publication_delete", "ResearchPublication", id, null);
    }

    /** Department summary for research managers. */
    @Transactional(readOnly = true)
    public List<SummaryRow> summary(Integer year) {
        currentUser.require("research.manage");
        return jdbc.query("""
                select d.name,
                  (select count(*) from research_projects p where p.department_id = d.id and p.status = 'ACTIVE'),
                  (select coalesce(sum(grant_amount), 0) from research_projects p where p.department_id = d.id and p.status in ('ACTIVE','COMPLETED')),
                  (select count(*) from research_publications b where b.department_id = d.id and b.pub_type = 'JOURNAL' and (cast(? as int) is null or b.pub_year = ?)),
                  (select count(*) from research_publications b where b.department_id = d.id and b.pub_type = 'CONFERENCE' and (cast(? as int) is null or b.pub_year = ?)),
                  (select count(*) from research_publications b where b.department_id = d.id and b.pub_type not in ('JOURNAL','CONFERENCE') and (cast(? as int) is null or b.pub_year = ?))
                from departments d order by d.name
                """, (rs, i) -> new SummaryRow(rs.getString(1), rs.getInt(2), rs.getBigDecimal(3), rs.getInt(4), rs.getInt(5), rs.getInt(6)),
                year, year, year, year, year, year);
    }

    // ================================================================== access

    private AuthContext requireStaff() {
        AuthContext ctx = currentUser.get();
        boolean staff = ctx.has("research.submit") || ctx.has("research.manage")
                || jdbc.queryForObject("select count(*) from staff where user_id = ?", Integer.class, ctx.userId()) > 0;
        if (!staff) throw ApiException.forbidden("Research records are available to staff");
        return ctx;
    }

    boolean isTeam(AuthContext ctx, UUID projectId) {
        Integer n = jdbc.queryForObject("""
                select count(*) from research_projects p where p.id = ? and (p.pi_user_id = ? or exists
                  (select 1 from research_collaborators c where c.project_id = p.id and c.user_id = ?))
                """, Integer.class, projectId, ctx.userId(), ctx.userId());
        return (n != null && n > 0) || ctx.hasCollegeWide("research.manage");
    }

    private void requireEditor(AuthContext ctx, Map<String, Object> p) {
        if (!ctx.isUser((UUID) p.get("pi_user_id")) && !ctx.hasCollegeWide("research.manage")) {
            throw ApiException.forbidden("Only the principal investigator or a research manager can change the project");
        }
    }

    private void requireEditorOrMember(AuthContext ctx, UUID projectId) {
        if (!isTeam(ctx, projectId)) throw ApiException.forbidden("You are not on that project");
    }

    private Map<String, Object> lock(UUID id) {
        return jdbc.queryForList("select * from research_projects where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Project"));
    }

    private ProjectView view(AuthContext ctx, UUID id) {
        Map<String, Object> p = jdbc.queryForList("""
                select p.*, u.display_name pi_name, d.name dept_name,
                  (select count(*) from research_publications b where b.project_id = p.id) pubs
                from research_projects p join users u on u.id = p.pi_user_id left join departments d on d.id = p.department_id where p.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Project"));
        List<Collaborator> team = jdbc.query("""
                select c.id, c.user_id, coalesce(u.display_name, c.external_name), c.affiliation, c.role from research_collaborators c
                left join users u on u.id = c.user_id where c.project_id = ? order by c.role, 3
                """, (rs, i) -> new Collaborator(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5)), id);
        boolean editor = ctx.isUser((UUID) p.get("pi_user_id")) || ctx.hasCollegeWide("research.manage");
        return new ProjectView(id, (String) p.get("title"), (String) p.get("abstract"), (UUID) p.get("pi_user_id"), (String) p.get("pi_name"),
                (UUID) p.get("department_id"), (String) p.get("dept_name"), (String) p.get("funding_agency"), (BigDecimal) p.get("grant_amount"),
                (String) p.get("currency"), date(p.get("start_date")), date(p.get("end_date")), (String) p.get("status"),
                (Boolean) p.get("ethics_required"), (String) p.get("ethics_status"), (UUID) p.get("ethics_request_id"),
                ((Number) p.get("version")).longValue(), team, ((Number) p.get("pubs")).intValue(), editor);
    }

    private PublicationView publication(AuthContext ctx, ResultSet rs) throws SQLException {
        UUID owner = rs.getObject("owner_user_id", UUID.class);
        return new PublicationView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("project_title"), owner,
                rs.getString("owner_name"), rs.getString("dept_name"), rs.getString("pub_type"), rs.getString("title"), rs.getString("authors"),
                rs.getString("venue"), rs.getInt("pub_year"), rs.getString("doi"), rs.getString("url"), rs.getString("indexed_in"),
                ctx.isUser(owner) || ctx.hasCollegeWide("research.manage"));
    }

    private static void validateDates(ProjectInput in) {
        if (in.startDate() != null && in.endDate() != null && in.endDate().isBefore(in.startDate())) {
            throw ApiException.badRequest("invalid_dates", "The end date is before the start date");
        }
    }

    private static LocalDate date(Object o) {
        return o == null ? null : o instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) o;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    Optional<UUID> exists(UUID id) {
        return jdbc.queryForList("select id from research_projects where id = ?", UUID.class, id).stream().findFirst();
    }

    /** RESEARCH_ETHICS outcome → project ethics status. */
    @Component
    public static class EthicsApproval implements ApprovalEffectHandler {
        private final ResearchService service;

        public EthicsApproval(@Lazy ResearchService service) {
            this.service = service;
        }

        @Override
        public String requestType() {
            return ETHICS;
        }

        @Override
        public void onApproved(ApprovalRequest r) {
            apply(r, "APPROVED");
        }

        @Override
        public void onRejected(ApprovalRequest r) {
            apply(r, "REJECTED");
        }

        @Override
        public void onReturned(ApprovalRequest r) {
            apply(r, "RETURNED");
        }

        @Override
        public void onCancelled(ApprovalRequest r) {
            apply(r, "CANCELLED");
        }

        @Override
        public void onRevoked(ApprovalRequest r) {
            apply(r, "REVOKED");
        }

        private void apply(ApprovalRequest r, String outcome) {
            if (SUBJECT.equals(r.getSubjectType()) && r.getSubjectId() != null) service.onEthicsDecision(r.getSubjectId(), outcome);
        }
    }

    /** Protocols and grant documents: the project team and research managers. */
    @Component
    public static class ProjectFiles implements FileAccessPolicy {
        private final ResearchService service;

        public ProjectFiles(@Lazy ResearchService service) {
            this.service = service;
        }

        @Override
        public String entityType() {
            return SUBJECT;
        }

        @Override
        public boolean canAttach(AuthContext ctx, UUID id) {
            return service.exists(id).isPresent() && service.isTeam(ctx, id);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID id) {
            return service.exists(id).isPresent() && (service.isTeam(ctx, id) || ctx.has("research.manage"));
        }
    }
}
