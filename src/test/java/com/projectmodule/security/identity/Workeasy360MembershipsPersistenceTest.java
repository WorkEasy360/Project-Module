package com.projectmodule.security.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.projectmodule.account.domain.WorkspaceRole;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The PostgreSQL tenants and memberships of WorkEasy360 organizations ({@code V25}): the creator is admin, a
 * joiner gets the role from the token once, and two first sign-ins at once still make exactly one creator.
 * Runs without the usual per-test rollback because the store opens its own transactions.
 *
 * <p>Skipped unless {@code PROJECTMODULE_TEST_DB_URL} is set, like every other persistence test here.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "PROJECTMODULE_TEST_DB_URL", matches = ".+")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({JdbcWorkeasy360Memberships.class, Workeasy360MembershipsPersistenceTest.Config.class})
@DisplayName("WorkEasy360 tenants and memberships (PostgreSQL)")
class Workeasy360MembershipsPersistenceTest {

    @TestConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC);
        }
    }

    @Autowired
    private JdbcWorkeasy360Memberships memberships;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> organizations = new ArrayList<>();

    private UUID newOrganization() {
        UUID organization = UUID.randomUUID();
        organizations.add(organization);
        return organization;
    }

    @AfterEach
    void clean() {
        for (UUID organization : organizations) {
            jdbc.update("DELETE FROM workeasy360_memberships WHERE organization_id = ?", organization);
            jdbc.update("DELETE FROM workeasy360_tenants WHERE organization_id = ?", organization);
        }
    }

    @Test
    @DisplayName("the first sign-in creates the tenant; its creator is admin even when the token says member")
    void creator() {
        UUID organization = newOrganization();
        UUID creator = UUID.randomUUID();

        assertThat(memberships.join(organization, creator, WorkspaceRole.MEMBER, "member")).isEqualTo(WorkspaceRole.ADMIN);

        assertThat(jdbc.queryForObject("SELECT created_by FROM workeasy360_tenants WHERE organization_id = ?",
                UUID.class, organization)).isEqualTo(creator);
        assertThat(memberships.roleOf(organization, creator)).contains(WorkspaceRole.ADMIN);
    }

    @Test
    @DisplayName("a joiner gets the role from the token, with the accepted claim kept; an unknown person has none")
    void joiner() {
        UUID organization = newOrganization();
        memberships.join(organization, UUID.randomUUID(), WorkspaceRole.MEMBER, null);
        UUID admin = UUID.randomUUID();
        UUID viewer = UUID.randomUUID();

        assertThat(memberships.join(organization, admin, WorkspaceRole.ADMIN, "admin")).isEqualTo(WorkspaceRole.ADMIN);
        assertThat(memberships.join(organization, viewer, WorkspaceRole.MEMBER, "viewer")).isEqualTo(WorkspaceRole.MEMBER);

        assertThat(jdbc.queryForObject("SELECT product_role FROM workeasy360_memberships WHERE organization_id = ? "
                + "AND user_id = ?", String.class, organization, viewer)).isEqualTo("viewer");
        assertThat(memberships.roleOf(organization, UUID.randomUUID())).isEmpty();
        assertThat(memberships.roleOf(UUID.randomUUID(), admin)).as("a role is per organization").isEmpty();
    }

    @Test
    @DisplayName("the role is decided when the membership is created and never re-synced")
    void notResynced() {
        UUID organization = newOrganization();
        UUID creator = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        memberships.join(organization, creator, WorkspaceRole.MEMBER, null);
        memberships.join(organization, member, WorkspaceRole.MEMBER, "member");

        assertThat(memberships.join(organization, member, WorkspaceRole.ADMIN, "admin")).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(memberships.join(organization, creator, WorkspaceRole.MEMBER, "member")).isEqualTo(WorkspaceRole.ADMIN);
        assertThat(jdbc.queryForObject("SELECT product_role FROM workeasy360_memberships WHERE organization_id = ? "
                + "AND user_id = ?", String.class, organization, member)).isEqualTo("member");
    }

    @Test
    @DisplayName("eight first sign-ins for one new organization at once: exactly one creator, exactly one admin")
    void concurrentFirstSignIns() throws Exception {
        UUID organization = newOrganization();
        int people = 8;
        ExecutorService pool = Executors.newFixedThreadPool(people);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<WorkspaceRole>> roles = new ArrayList<>();
            for (int i = 0; i < people; i++) {
                roles.add(pool.submit(() -> {
                    go.await();
                    return memberships.join(organization, UUID.randomUUID(), WorkspaceRole.MEMBER, null);
                }));
            }
            go.countDown();
            int admins = 0;
            for (Future<WorkspaceRole> role : roles) {
                if (role.get(30, TimeUnit.SECONDS) == WorkspaceRole.ADMIN) {
                    admins++;
                }
            }
            assertThat(admins).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workeasy360_tenants WHERE organization_id = ?",
                Integer.class, organization)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workeasy360_memberships WHERE organization_id = ? "
                + "AND workspace_role = 'ADMIN'", Integer.class, organization)).isEqualTo(1);
    }

    @Test
    @DisplayName("the database itself refuses a role Easy Project does not have, and a membership without a tenant")
    void constraints() {
        UUID organization = newOrganization();
        memberships.join(organization, UUID.randomUUID(), WorkspaceRole.MEMBER, null);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO workeasy360_memberships (organization_id, user_id, "
                + "workspace_role, created_at) VALUES (?, ?, 'OWNER', now())", organization, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO workeasy360_memberships (organization_id, user_id, "
                + "workspace_role, created_at) VALUES (?, ?, 'MEMBER', now())", UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
