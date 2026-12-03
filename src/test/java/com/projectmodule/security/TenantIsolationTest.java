package com.projectmodule.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.projectmodule.security.support.FakeWorkeasy360;
import com.projectmodule.security.support.TestClientKeys;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Tenant isolation with the whole application and PostgreSQL: a WorkEasy360 sign-in for organization X can never
 * read organization Y, not even the same person, not even a project they own, and not by sending identity
 * headers. Each WorkEasy360 organization is exactly one tenant. Only WorkEasy360 is faked ({@link FakeWorkeasy360}).
 *
 * <p>Skipped unless {@code PROJECTMODULE_TEST_DB_URL} is set, like every other real-database test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "PROJECTMODULE_TEST_DB_URL", matches = ".+")
@DisplayName("Tenant isolation: a WorkEasy360 sign-in for organization X never reads organization Y")
class TenantIsolationTest {

    private static final FakeWorkeasy360 FAKE = FakeWorkeasy360.shared();

    @DynamicPropertySource
    static void workeasy360(DynamicPropertyRegistry registry) {
        registry.add("workeasy360.issuer", FAKE::issuer);
        registry.add("workeasy360.client-id", () -> FakeWorkeasy360.CLIENT_ID);
        registry.add("workeasy360.redirect-uri", () -> FakeWorkeasy360.REDIRECT_URI);
        registry.add("workeasy360.key-id", () -> TestClientKeys.RSA_KEY_ID);
        registry.add("workeasy360.private-key-file", () -> TestClientKeys.RSA_FILE.toString());
        registry.add("workeasy360.http-timeout", () -> "3s");
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> organizations = new ArrayList<>();
    private final List<String> subjects = new ArrayList<>();

    @BeforeEach
    void reset() {
        FAKE.reset();
    }

    @AfterEach
    void clean() {
        for (String organization : organizations) {
            UUID id = UUID.fromString(organization);
            jdbc.update("DELETE FROM workeasy360_memberships WHERE organization_id = ?", id);
            jdbc.update("DELETE FROM workeasy360_tenants WHERE organization_id = ?", id);
        }
        for (String subject : subjects) {
            jdbc.update("DELETE FROM signed_in_sessions WHERE subject = ?", subject);
            jdbc.update("DELETE FROM federated_identities WHERE subject = ?", subject);
        }
    }

    private String organization() {
        String organization = UUID.randomUUID().toString();
        organizations.add(organization);
        return organization;
    }

    private String person() {
        String subject = UUID.randomUUID().toString();
        subjects.add(subject);
        return subject;
    }

    /** A full sign-in for {@code subject} to {@code organization}, as the launcher starts it. */
    private MockHttpSession signIn(String organization, String subject) throws Exception {
        MvcResult start = mvc.perform(get("/api/auth/workeasy360/start").param("organization", organization))
                .andReturn();
        String location = start.getResponse().getHeader("Location");
        assertThat(location).startsWith(FAKE.issuer());
        FakeWorkeasy360.Authorization authorization = FAKE.parse(location);
        String code = FAKE.issueCode(authorization, spec -> spec.subject = subject);
        MvcResult callback = mvc.perform(get("/api/auth/callback/workeasy360")
                        .param("code", code)
                        .param("state", authorization.state())
                        .session((MockHttpSession) start.getRequest().getSession(false)))
                .andReturn();
        assertThat(callback.getResponse().getHeader("Location")).as("signed in").isEqualTo("/");
        MockHttpSession session = (MockHttpSession) callback.getRequest().getSession(false);
        mvc.perform(get("/api/auth/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.id").value(organization));
        return session;
    }

    private String createProject(MockHttpSession session, String name) throws Exception {
        Cookie csrf = mvc.perform(get("/api/auth/session").session(session)).andReturn()
                .getResponse().getCookie("__Host-XSRF-TOKEN");
        assertThat(csrf).as("the CSRF cookie").isNotNull();
        String body = mvc.perform(post("/api/v1/projects").session(session)
                        .cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"priority\":\"HIGH\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private List<String> listedProjectIds(MockHttpSession session) throws Exception {
        String body = mvc.perform(get("/api/v1/projects").session(session))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.content[*].id");
    }

    @Test
    @DisplayName("the same person signed in to Y cannot list or read the project they own in X; in X they can")
    void samePersonOtherOrganization() throws Exception {
        String x = organization();
        String y = organization();
        String pat = person();
        MockHttpSession patInX = signIn(x, pat);
        MockHttpSession patInY = signIn(y, pat);

        String project = createProject(patInX, "Only in X");

        assertThat(listedProjectIds(patInX)).contains(project);
        mvc.perform(get("/api/v1/projects/" + project).session(patInX)).andExpect(status().isOk());
        assertThat(listedProjectIds(patInY)).doesNotContain(project);
        mvc.perform(get("/api/v1/projects/" + project).session(patInY)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("someone else's sign-in to Y sees nothing of X, and identity headers do not move it to X")
    void otherOrganizationAndHeaders() throws Exception {
        String x = organization();
        String y = organization();
        MockHttpSession inX = signIn(x, person());
        MockHttpSession inY = signIn(y, person());
        String project = createProject(inX, "X's plan");

        mvc.perform(get("/api/v1/projects/" + project).session(inY)
                        .header("X-Org-Id", x).header("X-User-Id", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        String body = mvc.perform(get("/api/v1/projects").session(inY).header("X-Org-Id", x))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((List<String>) JsonPath.read(body, "$.content[*].id")).doesNotContain(project);
        mvc.perform(get("/api/auth/session").session(inY).header("X-Org-Id", x))
                .andExpect(jsonPath("$.organization.id").value(y));
    }

    @Test
    @DisplayName("each WorkEasy360 organization is exactly one tenant, created at its first sign-in; its creator is admin")
    void oneTenantPerOrganization() throws Exception {
        String x = organization();
        String creator = person();
        signIn(x, creator);
        MockHttpSession second = signIn(x, person());
        signIn(x, creator);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workeasy360_tenants WHERE organization_id = ?",
                Integer.class, UUID.fromString(x))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT created_by FROM workeasy360_tenants WHERE organization_id = ?",
                UUID.class, UUID.fromString(x))).isEqualTo(UUID.fromString(creator));
        mvc.perform(get("/api/auth/session").session(second)).andExpect(jsonPath("$.workspaceRole").value("MEMBER"));
    }
}
