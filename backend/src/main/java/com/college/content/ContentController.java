package com.college.content;

import com.college.content.ContentDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ContentController {

    private final PostService posts;
    private final AchievementService achievements;

    public ContentController(PostService posts, AchievementService achievements) {
        this.posts = posts;
        this.achievements = achievements;
    }

    // ------------------------------------------------------------------ posts

    @GetMapping("/posts")
    public List<PostSummary> feed(@RequestParam(required = false) String kind) {
        return posts.feed(kind);
    }

    @GetMapping("/posts/manage")
    public List<PostSummary> manageable(@RequestParam(required = false) String status) {
        return posts.manageable(status);
    }

    @PostMapping("/posts")
    @ResponseStatus(HttpStatus.CREATED)
    public PostDetail create(@Valid @RequestBody PostInput body) {
        return posts.create(body);
    }

    @GetMapping("/posts/{id}")
    public PostDetail get(@PathVariable UUID id) {
        return posts.detail(id);
    }

    @PutMapping("/posts/{id}")
    public PostDetail update(@PathVariable UUID id, @Valid @RequestBody PostInput body) {
        return posts.update(id, body);
    }

    @PostMapping("/posts/{id}/submit")
    public PostDetail submit(@PathVariable UUID id) {
        return posts.submit(id);
    }

    @PostMapping("/posts/{id}/withdraw")
    public PostDetail withdraw(@PathVariable UUID id, @Valid @RequestBody WithdrawInput body) {
        return posts.withdraw(id, body);
    }

    @PostMapping("/posts/{id}/acknowledge")
    public PostDetail acknowledge(@PathVariable UUID id) {
        return posts.acknowledge(id);
    }

    @GetMapping("/posts/{id}/acknowledgments")
    public AckReport acknowledgments(@PathVariable UUID id) {
        return posts.acknowledgments(id);
    }

    // ------------------------------------------------------------------ achievements

    @GetMapping("/achievements/mine")
    public List<AchievementView> mine() {
        return achievements.mine();
    }

    @GetMapping("/achievements/review")
    public List<AchievementView> queue() {
        return achievements.verificationQueue();
    }

    @GetMapping("/achievements/published")
    public List<AchievementView> published() {
        return achievements.published();
    }

    @GetMapping("/achievements")
    public List<AchievementView> ofUser(@RequestParam UUID userId) {
        return achievements.ofUser(userId);
    }

    @PostMapping("/achievements")
    @ResponseStatus(HttpStatus.CREATED)
    public AchievementView create(@Valid @RequestBody AchievementInput body) {
        return achievements.create(body);
    }

    @GetMapping("/achievements/{id}")
    public AchievementView achievement(@PathVariable UUID id) {
        return achievements.detail(id);
    }

    @PutMapping("/achievements/{id}")
    public AchievementView update(@PathVariable UUID id, @Valid @RequestBody AchievementInput body) {
        return achievements.update(id, body);
    }

    @PostMapping("/achievements/{id}/submit")
    public AchievementView submitAchievement(@PathVariable UUID id) {
        return achievements.submitForVerification(id);
    }

    @PostMapping("/achievements/{id}/verification")
    public AchievementView verify(@PathVariable UUID id, @Valid @RequestBody VerifyInput body) {
        return achievements.verify(id, body);
    }

    @PostMapping("/achievements/{id}/publication")
    public AchievementView publish(@PathVariable UUID id, @RequestBody PublishInput body) {
        return achievements.requestPublication(id, body);
    }

    @PostMapping("/achievements/{id}/publication/withdraw")
    public AchievementView withdrawPublication(@PathVariable UUID id) {
        return achievements.withdrawPublication(id);
    }

    // ------------------------------------------------------------------ public site (no sign-in)

    @GetMapping("/public/posts")
    public List<PublicPost> publicPosts() {
        return posts.publicPosts();
    }

    @GetMapping("/public/posts/{id}")
    public PublicPost publicPost(@PathVariable UUID id) {
        return posts.publicPost(id);
    }

    @GetMapping("/public/achievements")
    public List<PublicAchievement> publicAchievements() {
        return achievements.publicList();
    }
}
