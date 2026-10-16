package com.college.reporting;

import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.web.Paging;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class ReportingController {

    private static final Logger log = LoggerFactory.getLogger(ReportingController.class);

    private final CurrentUser currentUser;
    private final List<DashboardContributor> contributors;
    private final List<SearchProvider> searchProviders;

    public ReportingController(CurrentUser currentUser, List<DashboardContributor> contributors,
                               List<SearchProvider> searchProviders) {
        this.currentUser = currentUser;
        this.contributors = contributors.stream().sorted(Comparator.comparingInt(DashboardContributor::order)).toList();
        this.searchProviders = searchProviders;
    }

    @GetMapping("/dashboard")
    @Transactional(readOnly = true)
    public Dashboard.View dashboard() {
        AuthContext ctx = currentUser.get();
        Dashboard d = new Dashboard();
        for (DashboardContributor c : contributors) {
            try {
                c.contribute(ctx, d);
            } catch (ApiException e) {
                // a contributor lacking scope simply contributes nothing
            } catch (RuntimeException e) {
                log.warn("Dashboard contributor {} failed: {}", c.getClass().getSimpleName(), e.getMessage());
            }
        }
        return d.view();
    }

    @GetMapping("/search")
    @Transactional(readOnly = true)
    public List<SearchProvider.Hit> search(@RequestParam String q) {
        AuthContext ctx = currentUser.get();
        String trimmed = q == null ? "" : q.trim();
        if (trimmed.length() < 2 || trimmed.length() > 100) {
            throw ApiException.badRequest("invalid_query", "Search text must be 2 to 100 characters");
        }
        String like = Paging.like(trimmed);
        List<SearchProvider.Hit> hits = new ArrayList<>();
        for (SearchProvider p : searchProviders) hits.addAll(p.search(ctx, like, trimmed, 10));
        return hits;
    }
}
