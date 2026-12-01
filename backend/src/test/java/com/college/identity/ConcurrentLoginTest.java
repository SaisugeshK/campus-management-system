package com.college.identity;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Found by the load tests: simultaneous sign-ins to one account must not fail each other with a conflict. */
class ConcurrentLoginTest extends IntegrationTestBase {

    @Test
    void simultaneousSignInsToOneAccountAllSucceed() throws Exception {
        UUID user = newUser("FACULTY", "CSE");
        String body = "{\"email\":\"" + emailOf(user) + "\",\"password\":\"Demo@12345\"}";
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> logins = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                logins.add(() -> mvc.perform(post("/api/v1/auth/login").with(csrf()).with(clientIp()).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andReturn().getResponse().getStatus());
            }
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(logins)) codes.add(f.get());
            assertThat(codes).containsOnly(200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select last_login_at is not null from users where id = ?", Boolean.class, user)).isTrue();
    }
}
