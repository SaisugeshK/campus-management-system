package com.college.support;

import com.college.demo.SeedSupport;
import com.college.notifications.OutboxWorker;
import com.college.shared.security.AppUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Integration tests run against a real PostgreSQL database (local campus_test by default, see application.yml test
 * profile; TEST_DB_URL overrides it, e.g. for CI). The schema is rebuilt with Flyway once per test context and the
 * synthetic foundation data (college, departments, one user per role) is loaded.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IntegrationTestBase.TestDatabaseConfig.class)
public abstract class IntegrationTestBase {

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected SeedSupport seed;
    @Autowired
    protected JsonMapper json;
    @Autowired
    protected OutboxWorker outbox;

    private static int ipCounter = 1;

    @TestConfiguration
    public static class TestDatabaseConfig {
        @Bean
        FlywayMigrationStrategy cleanMigrate() {
            return flyway -> {
                flyway.clean();
                flyway.migrate();
            };
        }

        /** Applies every synthetic demo seed step once, mirroring the demo environment. */
        @Bean
        ApplicationRunner testDataSeedRunner(java.util.List<com.college.demo.DemoSeedStep> steps, SeedSupport seed,
                                             TransactionTemplate tx, JdbcTemplate jdbc) {
            return args -> steps.stream().sorted(java.util.Comparator.comparingInt(com.college.demo.DemoSeedStep::order)).forEach(step ->
                    tx.executeWithoutResult(s -> {
                        Integer n = jdbc.queryForObject("select count(*) from demo_seed_steps where step = ?", Integer.class, step.name());
                        if (n == null || n == 0) {
                            step.apply(seed);
                            jdbc.update("insert into demo_seed_steps (step, applied_at) values (?, now())", step.name());
                        }
                    }));
        }
    }

    @BeforeEach
    void distinctClientAddress() {
        ipCounter++;
    }

    // ------------------------------------------------------------------ identities

    protected UUID user(String localPart) {
        return seed.userByEmail(localPart);
    }

    /** Creates an isolated active user with the given role (department code may be null). */
    protected UUID newUser(String role, String deptCode) {
        String local = role.toLowerCase() + "." + UUID.randomUUID().toString().substring(0, 8);
        UUID id = seed.user(local, "Test " + role + " " + local.substring(local.length() - 4));
        seed.grant(id, role, deptCode == null ? null : seed.dept(deptCode));
        return id;
    }

    protected String emailOf(UUID userId) {
        return jdbc.queryForObject("select email from users where id = ?", String.class, userId);
    }

    protected RequestPostProcessor as(UUID userId) {
        AppUserDetails p = new AppUserDetails(userId, emailOf(userId), null, true);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(p, null, List.of()));
    }

    protected RequestPostProcessor clientIp() {
        String ip = "10.0." + (ipCounter / 250) + "." + (ipCounter % 250 + 1);
        return r -> {
            r.setRemoteAddr(ip);
            return r;
        };
    }

    // ------------------------------------------------------------------ requests

    protected ResultActions getAs(UUID user, String url, Object... vars) throws Exception {
        return mvc.perform(get(url, vars).with(as(user)));
    }

    protected ResultActions postAs(UUID user, String url, Object body, Object... vars) throws Exception {
        return mvc.perform(withBody(post(url, vars), body).with(as(user)).with(csrf()));
    }

    protected ResultActions putAs(UUID user, String url, Object body, Object... vars) throws Exception {
        return mvc.perform(withBody(put(url, vars), body).with(as(user)).with(csrf()));
    }

    protected ResultActions deleteAs(UUID user, String url, Object... vars) throws Exception {
        return mvc.perform(delete(url, vars).with(as(user)).with(csrf()));
    }

    protected MockHttpServletRequestBuilder withBody(MockHttpServletRequestBuilder b, Object body) {
        if (body == null) return b;
        return b.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : json.writeValueAsString(body));
    }

    protected JsonNode body(ResultActions r) throws Exception {
        String s = r.andReturn().getResponse().getContentAsString();
        return s.isEmpty() ? null : json.readTree(s);
    }

    protected String latestEmailBody(String to) {
        outbox.processBatch();
        List<String> bodies = jdbc.queryForList(
                "select body from captured_emails where lower(to_address) = lower(?) order by created_at desc limit 1", String.class, to);
        return bodies.isEmpty() ? null : bodies.get(0);
    }

    protected static String tokenFrom(String emailBody) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("token=([A-Za-z0-9_-]+)").matcher(emailBody);
        if (!m.find()) throw new AssertionError("No token link in email: " + emailBody);
        return m.group(1);
    }
}
