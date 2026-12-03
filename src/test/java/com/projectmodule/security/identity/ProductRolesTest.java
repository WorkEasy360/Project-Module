package com.projectmodule.security.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.projectmodule.account.domain.WorkspaceRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("product_role -> Easy Project role (ADR-078)")
class ProductRolesTest {

    private final ProductRoles roles = new ProductRoles("member");

    @Test
    @DisplayName("admin is ADMIN")
    void admin() {
        assertThat(roles.forClaim("admin")).isEqualTo(WorkspaceRole.ADMIN);
    }

    @Test
    @DisplayName("member is MEMBER")
    void member() {
        assertThat(roles.forClaim("member")).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("viewer is MEMBER (Easy Project has no read-only role)")
    void viewer() {
        assertThat(roles.forClaim("viewer")).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("an unknown role is the default role")
    void unknown() {
        assertThat(roles.forClaim("billing_manager")).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("an absent claim is the default role")
    void absent() {
        assertThat(roles.forClaim(null)).isEqualTo(WorkspaceRole.MEMBER);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"owner", "super_admin", "superadmin", "superuser", "is_staff", "is_superuser"})
    @DisplayName("an attempt to get owner or a platform-wide right through the claim is the default role")
    void ownerAttempt(String claim) {
        assertThat(roles.forClaim(claim)).isEqualTo(WorkspaceRole.MEMBER);
        // Whatever the default is, "owner" is only ever that default, never a role of its own.
        assertThat(new ProductRoles("viewer").forClaim(claim)).isEqualTo(WorkspaceRole.MEMBER);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"Admin", "ADMIN", " admin", "admin ", "admin\n", "a", "1admin", "_admin", "admin-x",
            "admin.x", "adm in", "", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    @DisplayName("a claim that does not match ^[a-z][a-z0-9_]{1,31}$ counts as absent, even when it spells admin")
    void malformed(String claim) {
        assertThat(ProductRoles.accepted(claim)).isEmpty();
        assertThat(roles.forClaim(claim)).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("the longest allowed claim (32 characters) is accepted as a value")
    void longestAccepted() {
        String thirtyTwo = "a" + "b".repeat(31);
        assertThat(ProductRoles.accepted(thirtyTwo)).contains(thirtyTwo);
        assertThat(roles.forClaim(thirtyTwo)).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("a claim that is not a string (a list, an object, a number, a boolean) counts as absent")
    void notAString() {
        assertThat(roles.forClaim(List.of("admin"))).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(roles.forClaim(Map.of("role", "admin"))).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(roles.forClaim(1)).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(roles.forClaim(true)).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("WORKEASY360_DEFAULT_ROLE decides the absent and unknown cases, never a known one")
    void configuredDefault() {
        ProductRoles adminByDefault = new ProductRoles("admin");
        assertThat(adminByDefault.forClaim(null)).isEqualTo(WorkspaceRole.ADMIN);
        assertThat(adminByDefault.forClaim("unknown_role")).isEqualTo(WorkspaceRole.ADMIN);
        assertThat(adminByDefault.forClaim("member")).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(adminByDefault.forClaim("viewer")).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @DisplayName("the default role setting: member, viewer or admin in any case; empty is member; anything else is refused")
    void defaultRoleSetting() {
        assertThat(ProductRoles.known(null)).contains(WorkspaceRole.MEMBER);
        assertThat(ProductRoles.known(" ")).contains(WorkspaceRole.MEMBER);
        assertThat(ProductRoles.known("member")).contains(WorkspaceRole.MEMBER);
        assertThat(ProductRoles.known(" Viewer ")).contains(WorkspaceRole.MEMBER);
        assertThat(ProductRoles.known("ADMIN")).contains(WorkspaceRole.ADMIN);
        assertThat(ProductRoles.known("owner")).isEmpty();
        assertThat(ProductRoles.known("memebr")).isEmpty();
        // A refused setting (start-up refuses it outside local and test) never grants more than member.
        assertThat(new ProductRoles("owner").defaultRole()).isEqualTo(WorkspaceRole.MEMBER);
    }
}
