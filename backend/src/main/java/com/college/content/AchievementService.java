package com.college.content;

import com.college.approvals.ApprovalDtos;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.content.ContentDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Staff and student achievements (exams passed, certifications, FDPs, publications, patents, grants, awards...).
 * Two separate steps (PLAN.md 6.8): the owner's evidence is verified by a department verifier for the profile, and a
 * verified achievement may then be proposed for publication through the ACHIEVEMENT approval route. Evidence files
 * are visible only to the owner and verifiers.
 */
@Service
@Transactional
public class AchievementService {

    static final String SUBJECT = "Achievement";
    static final String REQUEST_TYPE = "ACHIEVEMENT";
    private static final Set<String> EDITABLE = Set.of("DRAFT", "RETURNED", "REJECTED");
    private static final Set<String> CAN_PROPOSE = Set.of("NONE", "RETURNED", "REJECTED", "WITHDRAWN");

    record Achievement(UUID id, UUID ownerUserId, String ownerKind, UUID departmentId, String category, String title,
                       String issuer, LocalDate achievedOn, String description, String evidenceUrl,
                       String verificationStatus, UUID verifiedBy, Instant verifiedAt, String verificationNote,
                       String publicationStatus, boolean publishPublic, Instant publishedAt, UUID approvalRequestId,
                       long version) {
    }

    private final JdbcTemplate jdbc;
    private final ApprovalService approvals;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;

    public AchievementService(JdbcTemplate jdbc, ApprovalService approvals, CurrentUser currentUser, AuditService audit,
                              NotificationService notifications) {
        this.jdbc = jdbc;
        this.approvals = approvals;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ================================================================== reading

    @Transactional(readOnly = true)
    public List<AchievementView> mine() {
        AuthContext ctx = currentUser.get();
        return jdbc.query("select * from achievements where owner_user_id = ? order by achieved_on desc", this::row, ctx.userId())
                .stream().map(a -> view(ctx, a, false)).toList();
    }

    /** Submitted achievements waiting for the current user's verification (never their own). */
    @Transactional(readOnly = true)
    public List<AchievementView> verificationQueue() {
        AuthContext ctx = currentUser.require("achievements.verify");
        Set<UUID> scope = ctx.departmentScope("achievements.verify");
        return jdbc.query("""
                select * from achievements where verification_status = 'SUBMITTED' and owner_user_id <> ?
                  and (cast(? as uuid[]) is null or department_id = any(cast(? as uuid[])))
                order by updated_at
                """, this::row, ctx.userId(), arr(scope), arr(scope)).stream().map(a -> view(ctx, a, false)).toList();
    }

    /** A person's achievements as their profile shows them to the current user. */
    @Transactional(readOnly = true)
    public List<AchievementView> ofUser(UUID userId) {
        AuthContext ctx = currentUser.get();
        return jdbc.query("select * from achievements where owner_user_id = ? order by achieved_on desc", this::row, userId).stream()
                .filter(a -> canSee(ctx, a)).map(a -> view(ctx, a, false)).toList();
    }

    @Transactional(readOnly = true)
    public List<AchievementView> published() {
        AuthContext ctx = currentUser.get();
        return jdbc.query("select * from achievements where publication_status = 'PUBLISHED' order by published_at desc limit 200", this::row)
                .stream().map(a -> view(ctx, a, false)).toList();
    }

    @Transactional(readOnly = true)
    public AchievementView detail(UUID id) {
        AuthContext ctx = currentUser.get();
        Achievement a = load(id);
        if (!canSee(ctx, a)) throw ApiException.notFound("Achievement");
        return view(ctx, a, true);
    }

    @Transactional(readOnly = true)
    public List<PublicAchievement> publicList() {
        return jdbc.query("""
                select a.id, u.display_name, d.name, a.category, a.title, a.issuer, a.achieved_on, a.description
                from achievements a join users u on u.id = a.owner_user_id left join departments d on d.id = a.department_id
                where a.publication_status = 'PUBLISHED' and a.publish_public order by a.published_at desc limit 50
                """, (rs, i) -> new PublicAchievement(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getString(8)));
    }

    // ================================================================== owner

    public AchievementView create(AchievementInput in) {
        AuthContext ctx = currentUser.require("achievements.submit");
        if (in.achievedOn().isAfter(LocalDate.now())) throw ApiException.badRequest("future_date", "The achievement date cannot be in the future");
        String kind = count("select count(*) from students where user_id = ?", ctx.userId()) > 0 ? "STUDENT" : "STAFF";
        UUID dept = "STUDENT".equals(kind)
                ? jdbc.queryForList("select p.department_id from students s join programs p on p.id = s.program_id where s.user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null)
                : jdbc.queryForList("select department_id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst()
                        .orElse(ctx.grants().stream().filter(g -> g.departmentId() != null && g.permissions().contains("achievements.submit"))
                                .map(g -> g.departmentId()).findFirst().orElse(null));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into achievements (id, owner_user_id, owner_kind, department_id, category, title, issuer, achieved_on, description,
                  evidence_url, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?, now(), now())
                """, id, ctx.userId(), kind, dept, in.category(), in.title().trim(), blank(in.issuer()), in.achievedOn(),
                blank(in.description()), blank(in.evidenceUrl()));
        history(id, "CREATED", null, ctx.userId());
        audit.record("achievement.create", SUBJECT, id, in.title());
        return view(ctx, load(id), true);
    }

    /** Only before verification (or after it was returned / rejected); editing a rejected record starts over. */
    public AchievementView update(UUID id, AchievementInput in) {
        AuthContext ctx = currentUser.get();
        Achievement a = lock(id);
        requireOwner(ctx, a);
        if (!EDITABLE.contains(a.verificationStatus())) throw ApiException.rule("locked", "Verified or submitted achievements cannot be edited");
        if (in.version() == null || in.version() != a.version()) throw ApiException.conflict("stale", "The achievement was changed elsewhere. Reload and try again.");
        if (in.achievedOn().isAfter(LocalDate.now())) throw ApiException.badRequest("future_date", "The achievement date cannot be in the future");
        jdbc.update("""
                update achievements set category = ?, title = ?, issuer = ?, achieved_on = ?, description = ?, evidence_url = ?,
                  verification_status = 'DRAFT', updated_at = now(), version = version + 1 where id = ?
                """, in.category(), in.title().trim(), blank(in.issuer()), in.achievedOn(), blank(in.description()), blank(in.evidenceUrl()), id);
        history(id, "EDITED", null, ctx.userId());
        audit.record("achievement.update", SUBJECT, id, in.title());
        return view(ctx, load(id), true);
    }

    public AchievementView submitForVerification(UUID id) {
        AuthContext ctx = currentUser.get();
        Achievement a = lock(id);
        requireOwner(ctx, a);
        if (!Set.of("DRAFT", "RETURNED").contains(a.verificationStatus())) throw ApiException.rule("invalid_state", "Only draft or returned achievements can be submitted");
        if (a.evidenceUrl() == null && evidenceFiles(id) == 0) {
            throw ApiException.rule("evidence_required", "Attach a certificate or other evidence, or give a link to it");
        }
        jdbc.update("update achievements set verification_status = 'SUBMITTED', updated_at = now(), version = version + 1 where id = ?", id);
        history(id, "SUBMITTED", null, ctx.userId());
        audit.record("achievement.submit", SUBJECT, id, a.title());
        List<UUID> verifiers = verifiers(a).stream().filter(u -> !u.equals(a.ownerUserId())).toList();
        notifications.notifyAll(verifiers, "achievement", "Achievement to verify: " + a.title(), null, "/achievements/" + id);
        return view(ctx, load(id), true);
    }

    /** Proposes a verified achievement for publication (ACHIEVEMENT route: department, then publisher). */
    public AchievementView requestPublication(UUID id, PublishInput in) {
        AuthContext ctx = currentUser.get();
        Achievement a = lock(id);
        requireOwner(ctx, a);
        if (!"VERIFIED".equals(a.verificationStatus())) throw ApiException.rule("not_verified", "Only verified achievements can be published");
        if (!CAN_PROPOSE.contains(a.publicationStatus())) throw ApiException.rule("invalid_state", "Publication is already " + a.publicationStatus().toLowerCase().replace('_', ' '));
        jdbc.update("update achievements set publish_public = ? where id = ?", in.publishPublic(), id);
        String title = "Achievement: " + a.title();
        if ("RETURNED".equals(a.publicationStatus()) && a.approvalRequestId() != null) {
            ApprovalRequest ar = approvals.get(a.approvalRequestId());
            approvals.revise(ar.getId(), new ApprovalDtos.ReviseRequest(title, null, null, "Publication proposed again", ar.getVersion()));
            approvals.submit(ar.getId());
        } else {
            ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, title, a.departmentId(), null,
                    Map.of("description", category(a.category()) + (in.publishPublic() ? " · public site" : " · campus only")), SUBJECT, id);
            jdbc.update("update achievements set approval_request_id = ? where id = ?", ar.getId(), id);
        }
        jdbc.update("""
                update achievements set publication_status = 'IN_REVIEW', updated_at = now(), version = version + 1
                where id = ? and publication_status <> 'PUBLISHED'
                """, id);
        history(id, "PUBLICATION_REQUESTED", in.publishPublic() ? "Public site" : "Campus only", ctx.userId());
        audit.record("achievement.publish_request", SUBJECT, id, a.title());
        return view(ctx, load(id), true);
    }

    /** The owner or a publisher takes a published achievement down. */
    public AchievementView withdrawPublication(UUID id) {
        AuthContext ctx = currentUser.get();
        Achievement a = lock(id);
        if (!a.ownerUserId().equals(ctx.userId()) && !ctx.hasCollegeWide("content.publish")) throw ApiException.forbidden("Only the owner or a publisher can withdraw it");
        if (!"PUBLISHED".equals(a.publicationStatus())) throw ApiException.rule("not_published", "The achievement is not published");
        jdbc.update("update achievements set publication_status = 'WITHDRAWN', updated_at = now(), version = version + 1 where id = ?", id);
        history(id, "PUBLICATION_WITHDRAWN", null, ctx.userId());
        audit.record("achievement.withdraw", SUBJECT, id, a.title());
        return view(ctx, load(id), true);
    }

    // ================================================================== verification

    public AchievementView verify(UUID id, VerifyInput in) {
        AuthContext ctx = currentUser.get();
        Achievement a = lock(id);
        if (!canVerify(ctx, a)) throw ApiException.forbidden("You cannot verify this achievement");
        if (!"SUBMITTED".equals(a.verificationStatus())) throw ApiException.conflict("not_submitted", "The achievement is not waiting for verification");
        String note = blank(in.note());
        if (!"VERIFY".equals(in.action()) && note == null) throw ApiException.badRequest("note_required", "Say what is missing or wrong");
        String status = switch (in.action()) {
            case "VERIFY" -> "VERIFIED";
            case "RETURN" -> "RETURNED";
            default -> "REJECTED";
        };
        jdbc.update("""
                update achievements set verification_status = ?, verified_by = ?, verified_at = now(), verification_note = ?,
                  updated_at = now(), version = version + 1 where id = ?
                """, status, ctx.userId(), note, id);
        history(id, status, note, ctx.userId());
        audit.record("achievement.verify", SUBJECT, id, status + ": " + a.title());
        notifications.notify(a.ownerUserId(), "achievement", "Achievement " + status.toLowerCase() + ": " + a.title(), note, "/achievements/" + id);
        return view(ctx, load(id), true);
    }

    // ================================================================== approval effects

    void beforeDecision(ApprovalRequest r, String action, boolean completes) {
        if (!completes || !"APPROVE".equals(action) || r.getSubjectId() == null) return;
        Achievement a = load(r.getSubjectId());
        if (a.publishPublic() && !currentUser.get().has("content.publish_public")) {
            throw ApiException.rule("public_permission_required", "Publishing on the public site needs the public publishing permission");
        }
        if (!"VERIFIED".equals(a.verificationStatus())) throw ApiException.rule("not_verified", "The achievement is no longer verified");
    }

    void onDecision(UUID id, String outcome) {
        Optional<Achievement> found = jdbc.query("select * from achievements where id = ? for update", this::row, id).stream().findFirst();
        if (found.isEmpty()) return;
        Achievement a = found.get();
        String status = switch (outcome) {
            case "APPROVED" -> "PUBLISHED";
            case "RETURNED" -> "RETURNED";
            case "REJECTED" -> "REJECTED";
            case "CANCELLED" -> "NONE";
            case "REVOKED" -> "WITHDRAWN";
            default -> null;
        };
        if (status == null) return;
        jdbc.update("""
                update achievements set publication_status = ?, published_at = case when ? = 'PUBLISHED' then now() else published_at end,
                  updated_at = now(), version = version + 1 where id = ?
                """, status, status, id);
        history(id, "PUBLICATION_" + status, null, null);
        notifications.notify(a.ownerUserId(), "achievement", "Achievement publication " + status.toLowerCase() + ": " + a.title(), null, "/achievements/" + id);
    }

    // ================================================================== access

    boolean canVerify(AuthContext ctx, Achievement a) {
        return !a.ownerUserId().equals(ctx.userId()) && (a.departmentId() == null
                ? ctx.hasCollegeWide("achievements.verify") : ctx.hasInDepartment("achievements.verify", a.departmentId()));
    }

    /** Owner and verifiers see everything; staff see verified profile entries; everyone sees published ones. */
    boolean canSee(AuthContext ctx, Achievement a) {
        if (a.ownerUserId().equals(ctx.userId()) || canVerify(ctx, a)) return true;
        if ("PUBLISHED".equals(a.publicationStatus())) return true;
        return "VERIFIED".equals(a.verificationStatus()) && count("select count(*) from staff where user_id = ?", ctx.userId()) > 0;
    }

    /** Evidence is private to the owner and verifiers. */
    boolean canReadEvidence(AuthContext ctx, UUID id) {
        return find(id).map(a -> a.ownerUserId().equals(ctx.userId()) || canVerify(ctx, a)).orElse(false);
    }

    boolean canAttachEvidence(AuthContext ctx, UUID id) {
        return find(id).map(a -> a.ownerUserId().equals(ctx.userId()) && EDITABLE.contains(a.verificationStatus())).orElse(false);
    }

    int pendingVerificationsFor(AuthContext ctx) {
        if (!ctx.has("achievements.verify")) return 0;
        Set<UUID> scope = ctx.departmentScope("achievements.verify");
        Integer n = jdbc.queryForObject("""
                select count(*) from achievements where verification_status = 'SUBMITTED' and owner_user_id <> ?
                  and (cast(? as uuid[]) is null or department_id = any(cast(? as uuid[])))
                """, Integer.class, ctx.userId(), arr(scope), arr(scope));
        return n == null ? 0 : n;
    }

    // ================================================================== helpers

    private List<UUID> verifiers(Achievement a) {
        return jdbc.queryForList("""
                select distinct ur.user_id from user_roles ur join role_permissions rp on rp.role_id = ur.role_id
                join users u on u.id = ur.user_id
                where rp.permission_key = 'achievements.verify' and ur.revoked_at is null and u.status = 'ACTIVE'
                  and ur.valid_from <= current_date and (ur.valid_to is null or ur.valid_to >= current_date)
                  and (ur.department_id = cast(? as uuid) or (ur.department_id is null and cast(? as uuid) is null))
                """, UUID.class, a.departmentId(), a.departmentId());
    }

    private AchievementView view(AuthContext ctx, Achievement a, boolean withHistory) {
        Map<String, Object> names = jdbc.queryForMap("""
                select (select display_name from users where id = ?) as owner, (select name from departments where id = ?) as dept,
                       (select display_name from users where id = ?) as verifier
                """, a.ownerUserId(), a.departmentId(), a.verifiedBy());
        boolean owner = a.ownerUserId().equals(ctx.userId());
        boolean verifier = canVerify(ctx, a);
        List<HistoryItem> history = withHistory && (owner || verifier) ? jdbc.query("""
                select h.action, h.note, u.display_name, h.created_at from achievement_history h left join users u on u.id = h.actor_id
                where h.achievement_id = ? order by h.created_at
                """, (rs, i) -> new HistoryItem(rs.getString(1), rs.getString(2), rs.getString(3), PostService.instant(rs, 4)), a.id()) : List.of();
        return new AchievementView(a.id(), a.ownerUserId(), (String) names.get("owner"), a.ownerKind(), a.departmentId(),
                (String) names.get("dept"), a.category(), a.title(), a.issuer(), a.achievedOn(), a.description(),
                owner || verifier ? a.evidenceUrl() : null, a.verificationStatus(), (String) names.get("verifier"), a.verifiedAt(),
                owner || verifier ? a.verificationNote() : null, a.publicationStatus(), a.publishPublic(), a.publishedAt(),
                owner || verifier ? a.approvalRequestId() : null, owner || verifier ? evidenceFiles(a.id()) : 0, a.version(),
                owner && EDITABLE.contains(a.verificationStatus()), verifier && "SUBMITTED".equals(a.verificationStatus()),
                owner && "VERIFIED".equals(a.verificationStatus()) && CAN_PROPOSE.contains(a.publicationStatus()), history);
    }

    private void history(UUID id, String action, String note, UUID actor) {
        jdbc.update("insert into achievement_history (id, achievement_id, action, note, actor_id, created_at) values (?,?,?,?,?, now())",
                UUID.randomUUID(), id, action, note, actor);
    }

    private int evidenceFiles(UUID id) {
        return count("select count(*) from stored_files where linked_entity_type = ? and linked_entity_id = ? and deleted_at is null", SUBJECT, id);
    }

    private void requireOwner(AuthContext ctx, Achievement a) {
        if (!a.ownerUserId().equals(ctx.userId())) throw ApiException.forbidden("Only the owner can change this achievement");
    }

    Optional<Achievement> find(UUID id) {
        return jdbc.query("select * from achievements where id = ?", this::row, id).stream().findFirst();
    }

    private Achievement load(UUID id) {
        return find(id).orElseThrow(() -> ApiException.notFound("Achievement"));
    }

    private Achievement lock(UUID id) {
        return jdbc.query("select * from achievements where id = ? for update", this::row, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Achievement"));
    }

    private Achievement row(ResultSet rs, int i) throws SQLException {
        return new Achievement(rs.getObject("id", UUID.class), rs.getObject("owner_user_id", UUID.class), rs.getString("owner_kind"),
                rs.getObject("department_id", UUID.class), rs.getString("category"), rs.getString("title"), rs.getString("issuer"),
                rs.getObject("achieved_on", LocalDate.class), rs.getString("description"), rs.getString("evidence_url"),
                rs.getString("verification_status"), rs.getObject("verified_by", UUID.class), PostService.instant(rs, "verified_at"),
                rs.getString("verification_note"), rs.getString("publication_status"), rs.getBoolean("publish_public"),
                PostService.instant(rs, "published_at"), rs.getObject("approval_request_id", UUID.class), rs.getLong("version"));
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private static UUID[] arr(Set<UUID> scope) {
        return scope == null ? null : scope.toArray(new UUID[0]);
    }

    static String category(String c) {
        return switch (c) {
            case "EXAM_PASSED" -> "Exam passed";
            case "FDP" -> "Faculty development programme";
            default -> c.charAt(0) + c.substring(1).toLowerCase().replace('_', ' ');
        };
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
