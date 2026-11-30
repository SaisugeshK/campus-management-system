package com.college.content;

import com.college.approvals.ApprovalEffectHandler;
import com.college.approvals.domain.ApprovalRequest;
import com.college.files.FileAccessPolicy;
import com.college.reporting.Dashboard;
import com.college.reporting.DashboardContributor;
import com.college.shared.security.AuthContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Approval effects, file access, dashboard tiles and the scheduled-publication job for circulars and achievements. */
public final class ContentSupport {

    private ContentSupport() {
    }

    /** CIRCULAR route outcome → post status (exactly once, inside the decision transaction). */
    @Component
    public static class CircularApproval implements ApprovalEffectHandler {
        private final PostService posts;

        public CircularApproval(@Lazy PostService posts) {
            this.posts = posts;
        }

        @Override
        public String requestType() {
            return PostService.REQUEST_TYPE;
        }

        @Override
        public void beforeDecision(ApprovalRequest request, String action, boolean completesRequest) {
            if (PostService.SUBJECT.equals(request.getSubjectType())) posts.beforeDecision(request, action, completesRequest);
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
            if (PostService.SUBJECT.equals(r.getSubjectType()) && r.getSubjectId() != null) posts.onDecision(r.getSubjectId(), outcome);
        }
    }

    /** ACHIEVEMENT route outcome → publication status. Verification is separate and does not use this route. */
    @Component
    public static class AchievementApproval implements ApprovalEffectHandler {
        private final AchievementService achievements;

        public AchievementApproval(@Lazy AchievementService achievements) {
            this.achievements = achievements;
        }

        @Override
        public String requestType() {
            return AchievementService.REQUEST_TYPE;
        }

        @Override
        public void beforeDecision(ApprovalRequest request, String action, boolean completesRequest) {
            if (AchievementService.SUBJECT.equals(request.getSubjectType())) achievements.beforeDecision(request, action, completesRequest);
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
            if (AchievementService.SUBJECT.equals(r.getSubjectType()) && r.getSubjectId() != null) achievements.onDecision(r.getSubjectId(), outcome);
        }
    }

    /** Post attachments: the author attaches while editing; readers need the post's audience (or a public post). */
    @Component
    public static class PostFiles implements FileAccessPolicy {
        private final PostService posts;

        public PostFiles(@Lazy PostService posts) {
            this.posts = posts;
        }

        @Override
        public String entityType() {
            return PostService.SUBJECT;
        }

        @Override
        public boolean canAttach(AuthContext ctx, UUID id) {
            return posts.find(id).map(p -> p.createdBy().equals(ctx.userId()) && ("DRAFT".equals(p.status()) || "RETURNED".equals(p.status())))
                    .orElse(false);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID id) {
            return posts.find(id).map(p -> posts.canManage(ctx, p) || posts.isLiveFor(ctx.userId(), p)).orElse(false);
        }
    }

    /** Achievement evidence is private to the owner and verifiers. */
    @Component
    public static class AchievementFiles implements FileAccessPolicy {
        private final AchievementService achievements;

        public AchievementFiles(@Lazy AchievementService achievements) {
            this.achievements = achievements;
        }

        @Override
        public String entityType() {
            return AchievementService.SUBJECT;
        }

        @Override
        public boolean canAttach(AuthContext ctx, UUID id) {
            return achievements.canAttachEvidence(ctx, id);
        }

        @Override
        public boolean canRead(AuthContext ctx, UUID id) {
            return achievements.canReadEvidence(ctx, id);
        }
    }

    @Component
    public static class ContentDashboard implements DashboardContributor {
        private final NamedParameterJdbcTemplate named;
        private final AchievementService achievements;

        public ContentDashboard(NamedParameterJdbcTemplate named, @Lazy AchievementService achievements) {
            this.named = named;
            this.achievements = achievements;
        }

        @Override
        public int order() {
            return 40;
        }

        @Override
        @Transactional(readOnly = true)
        public void contribute(AuthContext ctx, Dashboard d) {
            Integer toAck = named.queryForObject("""
                    select count(*) from posts p join post_versions pv on pv.post_id = p.id and pv.version_no = p.published_version
                    where p.status <> 'WITHDRAWN' and pv.requires_ack and (pv.publish_at is null or pv.publish_at <= now())
                      and (pv.expires_at is null or pv.expires_at > now())
                      and not exists (select 1 from post_acknowledgments a where a.post_id = p.id and a.version_no = p.published_version and a.user_id = :u)
                      and """ + PostService.audienceMatch(":u", "p.id", "p.published_version"),
                    new MapSqlParameterSource("u", ctx.userId()), Integer.class);
            if (toAck != null && toAck > 0) d.alertTile("circulars-to-ack", "Circulars to acknowledge", toAck, null, "/posts", true);
            int toVerify = achievements.pendingVerificationsFor(ctx);
            if (toVerify > 0) d.alertTile("achievements-to-verify", "Achievements to verify", toVerify, null, "/achievements/review", true);
        }
    }

    /** Announces scheduled posts once their publish time arrives. */
    @Component
    public static class ContentJobs {
        private final PostService posts;

        public ContentJobs(@Lazy PostService posts) {
            this.posts = posts;
        }

        @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
        public void announceScheduled() {
            posts.notifyDue();
        }
    }
}
