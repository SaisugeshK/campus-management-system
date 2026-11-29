package com.college.organization;

import com.college.shared.config.AppProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Minimal, unauthenticated institution info for the sign-in screen: the college name and whether this is a demo
 * install (so demo accounts are offered only there). Nothing personal or configurable beyond that is exposed.
 */
@RestController
public class PublicInfoController {

    public record PublicInfo(String collegeName, String environment, boolean demo) {
    }

    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public PublicInfoController(JdbcTemplate jdbc, AppProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    @GetMapping("/api/v1/public/info")
    public PublicInfo info() {
        List<String> names = jdbc.queryForList("select name from colleges order by created_at limit 1", String.class);
        return new PublicInfo(names.isEmpty() ? "College Portal" : names.get(0), props.environment(), props.isDemo());
    }
}
