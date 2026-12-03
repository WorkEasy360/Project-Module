package com.projectmodule.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.projectmodule.account.domain.WorkspaceRole;
import com.projectmodule.security.support.FakeWorkeasy360;
import com.projectmodule.security.support.SsoFlowTestBase;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The role a WorkEasy360 sign-in gets in its organization (platform ADR-078), through the real security chain:
 * the tenant's creator is admin, everyone else what their {@code product_role} maps to, decided once.
 */
@DisplayName("Sign in with Workeasy360: the product_role and the tenant's creator")
class ProductRoleSignInTest extends SsoFlowTestBase {

    /** Signs a person in to {@code organization} and returns the session. */
    private MockHttpSession signInTo(String organization, String subject, Consumer<FakeWorkeasy360.IdTokenSpec> more)
            throws Exception {
        MvcResult result = signInFresh("organization=" + organization, spec -> {
            spec.subject = subject;
            more.accept(spec);
        });
        assertThat(ssoError(result)).as("sign-in failed: %s", location(result)).isNull();
        return sessionOf(result);
    }

    private MockHttpSession signInWithRole(String organization, String subject, String productRole) throws Exception {
        return signInTo(organization, subject, spec -> {
            if (productRole != null) {
                spec.extra.put("product_role", productRole);
            }
        });
    }

    private String roleInSession(MockHttpSession session) throws Exception {
        String body = mvc.perform(get("/api/auth/session").session(session))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(body, "$.workspaceRole");
    }

    /** An organization whose tenant already exists (someone else created it). */
    private String existingOrganization() throws Exception {
        String organization = UUID.randomUUID().toString();
        signInWithRole(organization, UUID.randomUUID().toString(), null);
        return organization;
    }

    @Test
    @DisplayName("the first person to sign in for an organization creates its tenant and is admin, whatever the claim")
    void creatorIsAdmin() throws Exception {
        String organization = UUID.randomUUID().toString();
        String creator = UUID.randomUUID().toString();

        MockHttpSession session = signInWithRole(organization, creator, "member");

        mvc.perform(get("/api/auth/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.id").value(organization))
                .andExpect(jsonPath("$.workspaceRole").value("ADMIN"));
        assertThat(memberships.creatorOf(UUID.fromString(organization))).contains(UUID.fromString(creator));
    }

    @ParameterizedTest(name = "product_role {0} -> {1}")
    @CsvSource(nullValues = "ABSENT", value = {
            "admin, ADMIN",
            "member, MEMBER",
            "viewer, MEMBER",
            "billing_manager, MEMBER",
            "ABSENT, MEMBER",
            "owner, MEMBER",
            "super_admin, MEMBER",
            "Admin, MEMBER",
            "ADMIN, MEMBER"})
    @DisplayName("anyone else gets the role their product_role maps to; unknown, absent, malformed or owner is the default")
    void joinerGetsTheMappedRole(String productRole, String expected) throws Exception {
        String organization = existingOrganization();

        MockHttpSession session = signInWithRole(organization, UUID.randomUUID().toString(), productRole);

        assertThat(roleInSession(session)).isEqualTo(expected);
    }

    @Test
    @DisplayName("organization_roles never grants anything: owner there, and no product_role, is the default role")
    void organizationRolesAreIgnored() throws Exception {
        String organization = existingOrganization();

        MockHttpSession session = signInTo(organization, UUID.randomUUID().toString(),
                spec -> spec.extra.put("organization_roles", List.of("owner", "admin")));

        assertThat(roleInSession(session)).isEqualTo("MEMBER");
    }

    @Test
    @DisplayName("the role is applied when the membership is created only: later tokens do not change it")
    void roleIsNotResynced() throws Exception {
        String organization = existingOrganization();
        String member = UUID.randomUUID().toString();
        String admin = UUID.randomUUID().toString();
        assertThat(roleInSession(signInWithRole(organization, member, "member"))).isEqualTo("MEMBER");
        assertThat(roleInSession(signInWithRole(organization, admin, "admin"))).isEqualTo("ADMIN");

        assertThat(roleInSession(signInWithRole(organization, member, "admin"))).isEqualTo("MEMBER");
        assertThat(roleInSession(signInWithRole(organization, admin, "member"))).isEqualTo("ADMIN");
        assertThat(memberships.roleOf(UUID.fromString(organization), UUID.fromString(member)))
                .contains(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("a role belongs to one organization: the creator of X is a member when joining Y")
    void roleIsPerOrganization() throws Exception {
        String x = UUID.randomUUID().toString();
        String y = existingOrganization();
        String person = UUID.randomUUID().toString();
        assertThat(roleInSession(signInWithRole(x, person, null))).isEqualTo("ADMIN");

        MockHttpSession inY = signInWithRole(y, person, null);

        mvc.perform(get("/api/auth/session").session(inY))
                .andExpect(jsonPath("$.organization.id").value(y))
                .andExpect(jsonPath("$.workspaceRole").value("MEMBER"));
    }

    @Test
    @DisplayName("the accepted product_role is kept with the membership; a malformed one is not")
    void acceptedClaimIsRecorded() throws Exception {
        String organization = existingOrganization();
        String viewer = UUID.randomUUID().toString();
        String malformed = UUID.randomUUID().toString();

        signInWithRole(organization, viewer, "viewer");
        signInWithRole(organization, malformed, "Admin");

        assertThat(memberships.productRoleOf(UUID.fromString(organization), UUID.fromString(viewer)))
                .contains("viewer");
        assertThat(memberships.productRoleOf(UUID.fromString(organization), UUID.fromString(malformed))).isEmpty();
    }
}
