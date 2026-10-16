package com.college.identity;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthIntegrationTest extends IntegrationTestBase {

    private static final String PW = "Demo@12345";

    private MockHttpSession login(String email, String password, int expectedStatus) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(session).with(csrf()).with(clientIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().is(expectedStatus));
        return session;
    }

    @Test
    void loginEstablishesSessionAndReturnsProfile() throws Exception {
        MockHttpSession s = login("hod.cse@college.example", PW, 200);
        mvc.perform(get("/api/v1/auth/me").session(s))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("hod.cse@college.example"))
                .andExpect(jsonPath("$.roles[?(@.code=='HOD')]").exists());
    }

    @Test
    void wrongPasswordAndUnknownEmailGetSameGenericError() throws Exception {
        var a = mvc.perform(post("/api/v1/auth/login").with(csrf()).with(clientIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"hod.cse@college.example\",\"password\":\"wrong-password-1\"}")).andExpect(status().isUnauthorized());
        var b = mvc.perform(post("/api/v1/auth/login").with(csrf()).with(clientIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"nobody@college.example\",\"password\":\"wrong-password-1\"}")).andExpect(status().isUnauthorized());
        assertThat(body(a).get("detail").asString()).isEqualTo(body(b).get("detail").asString()).isEqualTo("Invalid email or password");
    }

    @Test
    void repeatedFailuresLockTheAccountTemporarily() throws Exception {
        UUID u = newUser("FACULTY", "CSE");
        String email = emailOf(u);
        for (int i = 0; i < 5; i++) login(email, "bad-password-" + i, 401);
        login(email, PW, 429); // even the right password is refused during the lockout window
    }

    @Test
    void mutationsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/api/v1/requests").with(as(user("anita.rao"))).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("access_denied"));
    }

    @Test
    void apiRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/users")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("unauthenticated"));
    }

    @Test
    void suspendedUserSessionEndsAndLoginIsRefused() throws Exception {
        UUID u = newUser("FACULTY", "ECE");
        String email = emailOf(u);
        MockHttpSession s = login(email, PW, 200);
        postAs(user("admin"), "/api/v1/users/{id}/suspend", Map.of("reason", "Policy check"), u).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").session(s)).andExpect(status().isUnauthorized());
        login(email, PW, 401);
    }

    @Test
    void passwordResetUsesSingleUseExpiringTokenAndGenericResponse() throws Exception {
        UUID u = newUser("STUDENT", null);
        String email = emailOf(u);
        mvc.perform(post("/api/v1/auth/password-reset/request").with(csrf()).with(clientIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}")).andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/auth/password-reset/request").with(csrf()).with(clientIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"ghost@college.example\"}")).andExpect(status().isAccepted());
        String token = tokenFrom(latestEmailBody(email));
        String reset = "{\"token\":\"" + token + "\",\"password\":\"NewSecret123x\"}";
        mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(reset))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(reset))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_token"));
        login(email, "NewSecret123x", 200);
        login(email, PW, 401);
    }

    @Test
    void invitationActivatesAccount() throws Exception {
        UUID admin = user("admin");
        var created = postAs(admin, "/api/v1/users", Map.of("email", "invitee." + UUID.randomUUID().toString().substring(0, 6) + "@college.example",
                "displayName", "New Invitee", "roleCode", "FACULTY", "departmentId", seed.dept("MECH").toString()))
                .andExpect(status().isCreated());
        String email = body(created).get("user").get("email").asString();
        login(email, PW, 401); // not active yet
        String token = tokenFrom(latestEmailBody(email));
        mvc.perform(get("/api/v1/auth/invitations").param("token", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("New Invitee"));
        mvc.perform(post("/api/v1/auth/invitations/accept").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"password\":\"short\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/invitations/accept").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"password\":\"Welcome2026x\"}")).andExpect(status().isNoContent());
        login(email, "Welcome2026x", 200);
    }

    @Test
    void mfaRequiredAccountsNeedEmailedCode() throws Exception {
        UUID u = newUser("ACCOUNTANT", null);
        jdbc.update("update users set mfa_required = true where id = ?", u);
        String email = emailOf(u);
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/v1/auth/login").session(s).with(csrf()).with(clientIp()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PW))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mfaRequired").value(true));
        mvc.perform(get("/api/v1/auth/me").session(s)).andExpect(status().isUnauthorized());
        String mail = latestEmailBody(email);
        String code = mail.replaceAll("(?s).*code is (\\d{6}).*", "$1");
        mvc.perform(post("/api/v1/auth/login/otp").session(s).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"000000\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login/otp").session(s).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").session(s)).andExpect(status().isOk());
    }
}
