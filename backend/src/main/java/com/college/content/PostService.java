package com.college.content;

import com.college.approvals.ApprovalDtos;
import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.content.ContentDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Circulars and news (PLAN.md 6.8): author drafts → department review → publisher approval (CIRCULAR route) →
 * published to the approved audience on the approved date → notified → expires. Everything a reviewer approves is
 * kept per version; editing a published post starts a new version that is reviewed again while the published one
 * stays live. Audience rules are enforced for the feed, the detail view and attached files.
 */
@Service
@Transactional
public class PostService {

    static final String SUBJECT = "Post";
    static final String REQUEST_TYPE = "CIRCULAR";
    private static final Set<String> EDIT_IN_PLACE = Set.of("DRAFT", "RETURNED");
    private static final Set<String> EDIT_AS_NEW_VERSION = Set.of("PUBLISHED", "REJECTED");

    /** Post row plus the version rows it points at. */
    record Post(UUID id, String kind, String referenceNo, UUID departmentId, String status, int currentVersion,
                Integer publishedVersion, Integer notifiedVersion, Instant publishedAt, String withdrawnReason,
                UUID approvalRequestId, UUID createdBy, long version) {
    }

    record Version(int versionNo, String title, String body, String changeNote, boolean requiresAck, boolean isPublic,
                   Instant publishAt, Instant expiresAt, UUID createdBy, Instant createdAt) {
        boolean liveAt(Instant now) {
            return (publishAt == null || !publishAt.isAfter(now)) && (expiresAt == null || expiresAt.isAfter(now));
        }
    }

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ApprovalService approvals;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SequenceService sequences;
    private final AppProperties props;

    public PostService(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, ApprovalService approvals, CurrentUser currentUser,
                       AuditService audit, NotificationService notifications, SequenceService sequences, AppProperties props) {
        this.jdbc = jdbc;
        this.named = named;
        this.approvals = approvals;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.sequences = sequences;
        this.props = props;
    }

    // ================================================================== reading

    /** Live posts whose published version targets the current user. */
    @Transactional(readOnly = true)
    public List<PostSummary> feed(String kind) {
        AuthContext ctx = currentUser.get();
        String sql = """
                select p.id from posts p join post_versions pv on pv.post_id = p.id and pv.version_no = p.published_version
                where p.status <> 'WITHDRAWN' and (pv.publish_at is null or pv.publish_at <= now())
                  and (pv.expires_at is null or pv.expires_at > now())
                  and (cast(:kind as varchar) is null or p.kind = :kind)
                  and """ + audienceMatch(":u", "p.id", "p.published_version") + " order by coalesce(pv.publish_at, p.published_at) desc limit 200";
        List<UUID> ids = named.queryForList(sql, new MapSqlParameterSource("u", ctx.userId()).addValue("kind", blankToNull(kind)), UUID.class);
        return ids.stream().map(id -> summary(ctx, load(id))).toList();
    }

    /** Posts the current user wrote or may review / publish. */
    @Transactional(readOnly = true)
    public List<PostSummary> manageable(String status) {
        AuthContext ctx = currentUser.get();
        boolean all = ctx.hasCollegeWide("content.publish") || ctx.hasCollegeWide("content.review");
        Set<UUID> reviewDepts = ctx.departmentScope("content.review");
        UUID[] depts = reviewDepts == null ? new UUID[0] : reviewDepts.toArray(new UUID[0]);
        List<UUID> ids = jdbc.queryForList("""
                select id from posts where (created_by = ? or ? or department_id = any(cast(? as uuid[])))
                  and (cast(? as varchar) is null or status = ?)
                order by updated_at desc limit 300
                """, UUID.class, ctx.userId(), all, depts, blankToNull(status), blankToNull(status));
        return ids.stream().map(id -> summary(ctx, load(id))).toList();
    }

    @Transactional(readOnly = true)
    public PostDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        Post p = load(id);
        boolean manager = canManage(ctx, p);
        if (!manager && !isLiveFor(ctx.userId(), p)) throw ApiException.notFound("Post");
        return detailOf(ctx, p, manager);
    }

    // ================================================================== authoring

    public PostDetail create(PostInput in) {
        AuthContext ctx = currentUser.require("content.author");
        UUID dept = authorDepartment(ctx, in.departmentId());
        validate(in);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into posts (id, kind, department_id, status, current_version, created_by, created_at, updated_at)
                values (?,?,?, 'DRAFT', 1, ?, now(), now())
                """, id, in.kind(), dept, ctx.userId());
        insertVersion(id, 1, in, ctx.userId());
        audit.record("post.create", SUBJECT, id, in.title());
        return detailOf(ctx, load(id), true);
    }

    /**
     * Edits the version under work. Editing a published or rejected post starts a new version that must be reviewed
     * again; the published version stays live until the new one is approved.
     */
    public PostDetail update(UUID id, PostInput in) {
        AuthContext ctx = currentUser.get();
        Post p = lock(id);
        if (!p.createdBy().equals(ctx.userId())) throw ApiException.forbidden("Only the author can edit this post");
        if (in.version() == null || in.version() != p.version()) throw ApiException.conflict("stale", "The post was changed by someone else. Reload and try again.");
        validate(in);
        if (!p.kind().equals(in.kind())) throw ApiException.badRequest("kind_fixed", "A post's kind cannot change");
        if (EDIT_IN_PLACE.contains(p.status())) {
            jdbc.update("delete from post_versions where post_id = ? and version_no = ?", id, p.currentVersion());
            jdbc.update("delete from post_audiences where post_id = ? and version_no = ?", id, p.currentVersion());
            insertVersion(id, p.currentVersion(), in, ctx.userId());
            jdbc.update("update posts set updated_at = now(), version = version + 1 where id = ?", id);
            audit.record("post.update", SUBJECT, id, in.title());
        } else if (EDIT_AS_NEW_VERSION.contains(p.status())) {
            if (p.publishedVersion() != null && (in.changeNote() == null || in.changeNote().isBlank())) {
                throw ApiException.badRequest("change_note_required", "Describe what changed; the revision is reviewed again before it replaces the published version");
            }
            int next = p.currentVersion() + 1;
            insertVersion(id, next, in, ctx.userId());
            jdbc.update("""
                    update posts set current_version = ?, status = 'DRAFT', approval_request_id = null, updated_at = now(), version = version + 1
                    where id = ?
                    """, next, id);
            audit.record("post.revise", SUBJECT, id, "v" + next + ": " + in.title());
        } else {
            throw ApiException.rule("not_editable", "This post cannot be edited while it is " + p.status().toLowerCase().replace('_', ' '));
        }
        return detailOf(ctx, load(id), true);
    }

    /** Sends the current version through the CIRCULAR route (department review, then publisher). */
    public PostDetail submit(UUID id) {
        AuthContext ctx = currentUser.get();
        Post p = lock(id);
        if (!p.createdBy().equals(ctx.userId())) throw ApiException.forbidden("Only the author can submit this post");
        if (!EDIT_IN_PLACE.contains(p.status())) throw ApiException.rule("invalid_state", "Only draft or returned posts can be submitted");
        Version v = version(id, p.currentVersion()).orElseThrow();
        if (v.expiresAt() != null && !v.expiresAt().isAfter(Instant.now())) {
            throw ApiException.rule("already_expired", "The expiry date has passed; change it before submitting");
        }
        String title = label(p.kind()) + ": " + v.title() + (p.currentVersion() > 1 ? " (v" + p.currentVersion() + ")" : "");
        if ("RETURNED".equals(p.status()) && p.approvalRequestId() != null) {
            ApprovalRequest ar = approvals.get(p.approvalRequestId());
            approvals.revise(ar.getId(), new ApprovalDtos.ReviseRequest(title, null, null, "Post revised", ar.getVersion()));
            approvals.submit(ar.getId());
        } else {
            ApprovalRequest ar = approvals.submitForSubject(REQUEST_TYPE, title, p.departmentId(), null,
                    Map.of("description", audienceText(id, p.currentVersion()) + (v.isPublic() ? " · public" : "")), SUBJECT, id);
            jdbc.update("update posts set approval_request_id = ? where id = ?", ar.getId(), id);
        }
        // The engine may complete the request at once only if every stage was skipped; re-read the status.
        jdbc.update("update posts set status = 'IN_REVIEW', updated_at = now(), version = version + 1 where id = ? and status in ('DRAFT','RETURNED')", id);
        audit.record("post.submit", SUBJECT, id, title);
        return detailOf(ctx, load(id), true);
    }

    /** Publisher takes a live post down. History and acknowledgments are kept. */
    public PostDetail withdraw(UUID id, WithdrawInput in) {
        AuthContext ctx = currentUser.get();
        Post p = lock(id);
        if (!canPublish(ctx, p)) throw ApiException.forbidden("Only a publisher can withdraw a post");
        if ("WITHDRAWN".equals(p.status())) throw ApiException.conflict("already_withdrawn", "The post is already withdrawn");
        if ("IN_REVIEW".equals(p.status()) && p.approvalRequestId() != null) approvals.cancelForSubject(p.approvalRequestId(), "Post withdrawn");
        jdbc.update("update posts set status = 'WITHDRAWN', withdrawn_reason = ?, updated_at = now(), version = version + 1 where id = ?",
                in.reason().trim(), id);
        audit.record("post.withdraw", SUBJECT, id, in.reason());
        return detailOf(ctx, load(id), true);
    }

    public PostDetail acknowledge(UUID id) {
        AuthContext ctx = currentUser.get();
        Post p = load(id);
        if (!isLiveFor(ctx.userId(), p)) throw ApiException.notFound("Post");
        Version v = version(id, p.publishedVersion()).orElseThrow();
        if (!v.requiresAck()) throw ApiException.rule("no_ack_required", "This post does not ask for acknowledgment");
        int n = jdbc.update("""
                insert into post_acknowledgments (post_id, user_id, version_no, acknowledged_at) values (?,?,?, now())
                on conflict do nothing
                """, id, ctx.userId(), p.publishedVersion());
        if (n > 0) audit.record("post.acknowledge", SUBJECT, id, "v" + p.publishedVersion());
        return detailOf(ctx, p, canManage(ctx, p));
    }

    @Transactional(readOnly = true)
    public AckReport acknowledgments(UUID id) {
        AuthContext ctx = currentUser.get();
        Post p = load(id);
        if (!canManage(ctx, p)) throw ApiException.forbidden("Only the author, reviewers and publishers see acknowledgments");
        if (p.publishedVersion() == null) throw ApiException.rule("not_published", "The post is not published yet");
        MapSqlParameterSource params = new MapSqlParameterSource("id", id).addValue("v", p.publishedVersion());
        String audience = "from users u where u.status = 'ACTIVE' and " + audienceMatch("u.id", ":id", ":v");
        Integer size = named.queryForObject("select count(*) " + audience, params, Integer.class);
        Integer acked = named.queryForObject("""
                select count(*) from post_acknowledgments a where a.post_id = :id and a.version_no = :v
                """, params, Integer.class);
        List<PendingReader> pending = named.query("select u.id, u.display_name, u.email " + audience + """
                 and not exists (select 1 from post_acknowledgments a where a.post_id = :id and a.version_no = :v and a.user_id = u.id)
                order by u.display_name limit 200
                """, params, (rs, i) -> new PendingReader(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)));
        return new AckReport(p.publishedVersion(), size == null ? 0 : size, acked == null ? 0 : acked, pending);
    }

    // ================================================================== public

    @Transactional(readOnly = true)
    public List<PublicPost> publicPosts() {
        return jdbc.query(publicSql() + " order by coalesce(pv.publish_at, p.published_at) desc limit 50", this::mapPublic);
    }

    @Transactional(readOnly = true)
    public PublicPost publicPost(UUID id) {
        return jdbc.query(publicSql() + " and p.id = ?", this::mapPublic, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Post"));
    }

    private static String publicSql() {
        return """
                select p.id, p.kind, p.reference_no, pv.title, pv.body, coalesce(pv.publish_at, p.published_at)
                from posts p join post_versions pv on pv.post_id = p.id and pv.version_no = p.published_version
                where p.status <> 'WITHDRAWN' and pv.is_public and (pv.publish_at is null or pv.publish_at <= now())
                  and (pv.expires_at is null or pv.expires_at > now())
                """;
    }

    private PublicPost mapPublic(ResultSet rs, int i) throws SQLException {
        return new PublicPost(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), instant(rs, 6));
    }

    // ================================================================== approval effects

    void beforeDecision(ApprovalRequest r, String action, boolean completes) {
        if (!completes || !"APPROVE".equals(action) || r.getSubjectId() == null) return;
        Post p = load(r.getSubjectId());
        Version v = version(p.id(), p.currentVersion()).orElseThrow();
        if (v.isPublic() && !currentUser.get().has("content.publish_public")) {
            throw ApiException.rule("public_permission_required", "Publishing on the public site needs the public publishing permission");
        }
    }

    void onDecision(UUID id, String outcome) {
        Optional<Post> found = jdbc.query("select * from posts where id = ? for update", this::post, id).stream().findFirst();
        if (found.isEmpty()) return;
        Post p = found.get();
        if ("WITHDRAWN".equals(p.status())) return;
        switch (outcome) {
            case "APPROVED" -> {
                String ref = p.referenceNo();
                if (ref == null) {
                    int year = LocalDate.now(props.zone()).getYear();
                    String prefix = ("NEWS".equals(p.kind()) ? "NEWS-" : "CIR-") + year;
                    ref = sequences.format(prefix, 4, sequences.next("post:" + prefix));
                }
                jdbc.update("""
                        update posts set status = 'PUBLISHED', published_version = current_version, reference_no = ?, published_at = now(),
                          updated_at = now(), version = version + 1 where id = ?
                        """, ref, id);
                audit.record("post.publish", SUBJECT, id, ref + " v" + p.currentVersion());
                notifyDue();
            }
            case "RETURNED" -> setStatus(id, "RETURNED");
            case "REJECTED" -> setStatus(id, "REJECTED");
            case "CANCELLED" -> setStatus(id, "DRAFT");
            case "REVOKED" -> setStatus(id, "WITHDRAWN");
            default -> {
                return;
            }
        }
        if (!"APPROVED".equals(outcome)) {
            notifications.notify(p.createdBy(), "content", label(p.kind()) + " " + outcome.toLowerCase() + " in review", null, "/posts/" + id);
        }
    }

    /**
     * Notifies the audience of each published version once its publish time has come (scheduled posts are picked up
     * by {@link ContentSupport.ContentJobs}). Each version is announced at most once.
     */
    public int notifyDue() {
        List<UUID> due = jdbc.queryForList("""
                select p.id from posts p join post_versions pv on pv.post_id = p.id and pv.version_no = p.published_version
                where p.status <> 'WITHDRAWN' and p.published_version > coalesce(p.notified_version, 0)
                  and (pv.publish_at is null or pv.publish_at <= now()) and (pv.expires_at is null or pv.expires_at > now())
                for update of p skip locked
                """, UUID.class);
        for (UUID id : due) {
            Post p = load(id);
            Version v = version(id, p.publishedVersion()).orElseThrow();
            List<UUID> readers = named.queryForList("select u.id from users u where u.status = 'ACTIVE' and "
                            + audienceMatch("u.id", ":id", ":v"),
                    new MapSqlParameterSource("id", id).addValue("v", p.publishedVersion()), UUID.class);
            String title = (p.publishedVersion() > 1 ? "Updated " : "New ") + label(p.kind()).toLowerCase() + ": " + v.title();
            for (UUID reader : readers) {
                notifications.notify(reader, "content", title, v.requiresAck() ? "Please read and acknowledge" : null,
                        "/posts/" + id, "post:" + id + ":v" + p.publishedVersion());
            }
            jdbc.update("update posts set notified_version = published_version where id = ?", id);
        }
        return due.size();
    }

    // ================================================================== access

    boolean canManage(AuthContext ctx, Post p) {
        return p.createdBy().equals(ctx.userId()) || canReview(ctx, p) || canPublish(ctx, p);
    }

    private boolean canReview(AuthContext ctx, Post p) {
        return p.departmentId() == null ? ctx.hasCollegeWide("content.review") : ctx.hasInDepartment("content.review", p.departmentId());
    }

    private boolean canPublish(AuthContext ctx, Post p) {
        return ctx.hasCollegeWide("content.publish");
    }

    /** True when the published version is live and its audience includes the user. */
    boolean isLiveFor(UUID userId, Post p) {
        if (p.publishedVersion() == null || "WITHDRAWN".equals(p.status())) return false;
        Version v = version(p.id(), p.publishedVersion()).orElse(null);
        if (v == null || !v.liveAt(Instant.now())) return false;
        Boolean match = named.queryForObject("select " + audienceMatch(":u", ":id", ":v"),
                new MapSqlParameterSource("u", userId).addValue("id", p.id()).addValue("v", p.publishedVersion()), Boolean.class);
        return Boolean.TRUE.equals(match);
    }

    /** Whether the post's published version is public and live (for public file access). */
    boolean isPublicLive(UUID id) {
        return !jdbc.query(publicSql() + " and p.id = ?", this::mapPublic, id).isEmpty();
    }

    Optional<Post> find(UUID id) {
        return jdbc.query("select * from posts where id = ?", this::post, id).stream().findFirst();
    }

    /**
     * SQL condition: the user {@code user} matches an audience rule of version {@code versionExpr} of post
     * {@code postExpr}.
     */
    static String audienceMatch(String user, String postExpr, String versionExpr) {
        // Leading space: callers append this after text blocks, whose trailing spaces are stripped.
        return " " + """
                exists (select 1 from post_audiences a where a.post_id = %2$s and a.version_no = %3$s and (
                  a.audience = 'ALL'
                  or (a.audience = 'STAFF' and exists (select 1 from staff st where st.user_id = %1$s and st.status <> 'EXITED'))
                  or (a.audience = 'STUDENTS' and exists (select 1 from students s where s.user_id = %1$s and s.status = 'ACTIVE'))
                  or (a.audience = 'ROLE' and exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
                        where ur.user_id = %1$s and r.code = a.role_code and ur.revoked_at is null
                          and ur.valid_from <= current_date and (ur.valid_to is null or ur.valid_to >= current_date)))
                  or (a.audience = 'DEPARTMENT' and (exists (select 1 from staff st where st.user_id = %1$s and st.department_id = a.department_id and st.status <> 'EXITED')
                        or exists (select 1 from students s join programs pr on pr.id = s.program_id
                                   where s.user_id = %1$s and s.status = 'ACTIVE' and pr.department_id = a.department_id)))
                  or (a.audience = 'BATCH' and exists (select 1 from students s where s.user_id = %1$s and s.status = 'ACTIVE' and s.batch_id = a.batch_id))
                ))
                """.formatted(user, postExpr, versionExpr);
    }

    // ================================================================== helpers

    private UUID authorDepartment(AuthContext ctx, UUID requested) {
        if (requested != null) {
            if (!ctx.hasInDepartment("content.author", requested)) throw ApiException.forbidden("You cannot author posts for that department");
            return requested;
        }
        if (ctx.hasCollegeWide("content.author")) return null;
        return jdbc.queryForList("select department_id from staff where user_id = ?", UUID.class, ctx.userId()).stream()
                .filter(d -> ctx.hasInDepartment("content.author", d)).findFirst()
                .or(() -> ctx.grants().stream().filter(g -> g.departmentId() != null && g.permissions().contains("content.author"))
                        .map(g -> g.departmentId()).findFirst())
                .orElseThrow(() -> ApiException.badRequest("department_required", "Choose the department that reviews this post"));
    }

    private void validate(PostInput in) {
        if (in.publishAt() != null && in.expiresAt() != null && !in.expiresAt().isAfter(in.publishAt())) {
            throw ApiException.badRequest("invalid_dates", "The expiry must be after the publish date");
        }
        Set<String> seen = new HashSet<>();
        for (AudienceRule a : in.audiences()) {
            switch (a.audience()) {
                case "ROLE" -> {
                    if (a.roleCode() == null || count("select count(*) from roles where code = ?", a.roleCode()) == 0) {
                        throw ApiException.badRequest("unknown_role", "Choose a valid role for the audience");
                    }
                }
                case "DEPARTMENT" -> {
                    if (a.departmentId() == null || count("select count(*) from departments where id = ?", a.departmentId()) == 0) {
                        throw ApiException.badRequest("unknown_department", "Choose a valid department for the audience");
                    }
                }
                case "BATCH" -> {
                    if (a.batchId() == null || count("select count(*) from batches where id = ?", a.batchId()) == 0) {
                        throw ApiException.badRequest("unknown_batch", "Choose a valid batch for the audience");
                    }
                }
                default -> {
                }
            }
            if (!seen.add(a.audience() + a.roleCode() + a.departmentId() + a.batchId())) {
                throw ApiException.badRequest("duplicate_audience", "The same audience is listed twice");
            }
        }
    }

    private void insertVersion(UUID postId, int versionNo, PostInput in, UUID author) {
        jdbc.update("""
                insert into post_versions (id, post_id, version_no, title, body, change_note, requires_ack, is_public, publish_at, expires_at,
                  created_by, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?, now(), now())
                """, UUID.randomUUID(), postId, versionNo, in.title().trim(), in.body(), blankToNull(in.changeNote()), in.requiresAck(),
                in.isPublic(), ts(in.publishAt()), ts(in.expiresAt()), author);
        for (AudienceRule a : in.audiences()) {
            jdbc.update("""
                    insert into post_audiences (id, post_id, version_no, audience, role_code, department_id, batch_id) values (?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), postId, versionNo, a.audience(), "ROLE".equals(a.audience()) ? a.roleCode() : null,
                    "DEPARTMENT".equals(a.audience()) ? a.departmentId() : null, "BATCH".equals(a.audience()) ? a.batchId() : null);
        }
    }

    private PostDetail detailOf(AuthContext ctx, Post p, boolean manager) {
        // Readers see the published text; managers of a never-published post see the draft.
        Integer shown = p.publishedVersion() != null ? p.publishedVersion() : (manager ? p.currentVersion() : null);
        Version v = version(p.id(), shown == null ? p.currentVersion() : shown).orElseThrow();
        DraftText draft = null;
        if (manager && p.publishedVersion() != null && p.currentVersion() != p.publishedVersion()) {
            Version d = version(p.id(), p.currentVersion()).orElseThrow();
            draft = new DraftText(d.versionNo(), d.title(), d.body(), d.changeNote());
        }
        List<VersionInfo> versions = manager ? jdbc.query("""
                select pv.version_no, pv.title, pv.change_note, u.display_name, pv.created_at from post_versions pv
                left join users u on u.id = pv.created_by where pv.post_id = ? order by pv.version_no desc
                """, (rs, i) -> new VersionInfo(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), instant(rs, 5),
                p.publishedVersion() != null && rs.getInt(1) == p.publishedVersion()), p.id()) : List.of();
        boolean owner = p.createdBy().equals(ctx.userId());
        boolean live = isLiveFor(ctx.userId(), p);
        boolean acked = p.publishedVersion() != null && count(
                "select count(*) from post_acknowledgments where post_id = ? and version_no = ? and user_id = ?",
                p.id(), p.publishedVersion(), ctx.userId()) > 0;
        Version published = p.publishedVersion() == null ? null : version(p.id(), p.publishedVersion()).orElse(null);
        return new PostDetail(summary(ctx, p), v.title(), v.body(), shown, draft,
                audiences(p.id(), shown == null ? p.currentVersion() : (manager && draft != null ? p.currentVersion() : shown)),
                versions, manager ? p.approvalRequestId() : null,
                owner && (EDIT_IN_PLACE.contains(p.status()) || EDIT_AS_NEW_VERSION.contains(p.status())),
                owner && EDIT_IN_PLACE.contains(p.status()),
                canPublish(ctx, p) && !"WITHDRAWN".equals(p.status()),
                live && published != null && published.requiresAck() && !acked,
                manager && p.publishedVersion() != null, p.version());
    }

    private PostSummary summary(AuthContext ctx, Post p) {
        Version shown = version(p.id(), p.publishedVersion() != null ? p.publishedVersion() : p.currentVersion()).orElseThrow();
        String state;
        Instant now = Instant.now();
        if ("WITHDRAWN".equals(p.status())) state = "WITHDRAWN";
        else if (p.publishedVersion() == null) state = p.status();
        else if (shown.publishAt() != null && shown.publishAt().isAfter(now)) state = "SCHEDULED";
        else if (shown.expiresAt() != null && !shown.expiresAt().isAfter(now)) state = "EXPIRED";
        else state = "LIVE";
        Boolean acked = null;
        if (p.publishedVersion() != null && shown.requiresAck()) {
            acked = count("select count(*) from post_acknowledgments where post_id = ? and version_no = ? and user_id = ?",
                    p.id(), p.publishedVersion(), ctx.userId()) > 0;
        }
        String dept = p.departmentId() == null ? null
                : jdbc.queryForList("select name from departments where id = ?", String.class, p.departmentId()).stream().findFirst().orElse(null);
        String author = jdbc.queryForList("select display_name from users where id = ?", String.class, p.createdBy()).stream().findFirst().orElse(null);
        return new PostSummary(p.id(), p.kind(), p.referenceNo(), shown.title(), p.status(), state, p.departmentId(), dept,
                p.currentVersion(), p.publishedVersion(), shown.requiresAck(), shown.isPublic(), shown.publishAt(), shown.expiresAt(),
                p.publishedAt(), p.createdBy(), author, acked);
    }

    private List<AudienceRule> audiences(UUID postId, int versionNo) {
        return jdbc.query("""
                select a.audience, a.role_code, a.department_id, a.batch_id,
                  coalesce(r.name, d.name, b.name) from post_audiences a
                left join roles r on r.code = a.role_code left join departments d on d.id = a.department_id
                left join batches b on b.id = a.batch_id where a.post_id = ? and a.version_no = ? order by a.audience
                """, (rs, i) -> new AudienceRule(rs.getString(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getString(5)), postId, versionNo);
    }

    private String audienceText(UUID postId, int versionNo) {
        List<String> parts = new ArrayList<>();
        for (AudienceRule a : audiences(postId, versionNo)) {
            parts.add(switch (a.audience()) {
                case "ALL" -> "Everyone";
                case "STAFF" -> "All staff";
                case "STUDENTS" -> "All students";
                default -> a.label() == null ? a.audience() : a.label();
            });
        }
        return "Audience: " + String.join(", ", parts);
    }

    private Post load(UUID id) {
        return find(id).orElseThrow(() -> ApiException.notFound("Post"));
    }

    private Post lock(UUID id) {
        return jdbc.query("select * from posts where id = ? for update", this::post, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Post"));
    }

    private Optional<Version> version(UUID postId, int versionNo) {
        return jdbc.query("select * from post_versions where post_id = ? and version_no = ?", (rs, i) -> new Version(
                rs.getInt("version_no"), rs.getString("title"), rs.getString("body"), rs.getString("change_note"),
                rs.getBoolean("requires_ack"), rs.getBoolean("is_public"), instant(rs, "publish_at"), instant(rs, "expires_at"),
                rs.getObject("created_by", UUID.class), instant(rs, "created_at")), postId, versionNo).stream().findFirst();
    }

    private Post post(ResultSet rs, int i) throws SQLException {
        return new Post(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("reference_no"),
                rs.getObject("department_id", UUID.class), rs.getString("status"), rs.getInt("current_version"),
                (Integer) rs.getObject("published_version"), (Integer) rs.getObject("notified_version"),
                instant(rs, "published_at"), rs.getString("withdrawn_reason"), rs.getObject("approval_request_id", UUID.class),
                rs.getObject("created_by", UUID.class), rs.getLong("version"));
    }

    private void setStatus(UUID id, String status) {
        jdbc.update("update posts set status = ?, updated_at = now(), version = version + 1 where id = ?", status, id);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    static String label(String kind) {
        return "NEWS".equals(kind) ? "News" : "Circular";
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
