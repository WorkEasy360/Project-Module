package com.projectmodule.security.identity;

import com.projectmodule.account.domain.WorkspaceRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The PostgreSQL-backed {@link Workeasy360Memberships}.
 *
 * <p>Both inserts are {@code ON CONFLICT DO NOTHING} in one transaction. Two first sign-ins for the same
 * organization at once: the second insert of the tenant waits for the first transaction and then does nothing,
 * so exactly one person is the creator. Two first sign-ins of the same person at once: the second membership
 * insert does nothing and both read back the one stored role.
 *
 * <p>Plain JDBC rather than entities, like {@code JdbcSignInRecords}: every operation is a single statement on
 * a key.
 */
@Service
public class JdbcWorkeasy360Memberships implements Workeasy360Memberships {

    private static final String CREATE_TENANT = """
            INSERT INTO workeasy360_tenants (organization_id, created_by, created_at) VALUES (?, ?, ?)
            ON CONFLICT (organization_id) DO NOTHING""";
    private static final String CREATE_MEMBERSHIP = """
            INSERT INTO workeasy360_memberships (organization_id, user_id, workspace_role, product_role, created_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (organization_id, user_id) DO NOTHING""";
    private static final String ROLE_OF = """
            SELECT workspace_role FROM workeasy360_memberships WHERE organization_id = ? AND user_id = ?""";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public JdbcWorkeasy360Memberships(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public WorkspaceRole join(UUID organizationId, UUID userId, WorkspaceRole roleIfNew, String productRole) {
        return transactions.execute(status -> {
            OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            boolean creator = jdbc.update(CREATE_TENANT, organizationId, userId, now) == 1;
            WorkspaceRole role = creator ? WorkspaceRole.ADMIN : roleIfNew;
            jdbc.update(CREATE_MEMBERSHIP, organizationId, userId, role.name(), productRole, now);
            return read(organizationId, userId).orElseThrow(
                    () -> new IllegalStateException("The membership was not stored"));
        });
    }

    @Override
    public Optional<WorkspaceRole> roleOf(UUID organizationId, UUID userId) {
        return read(organizationId, userId);
    }

    private Optional<WorkspaceRole> read(UUID organizationId, UUID userId) {
        List<String> roles = jdbc.queryForList(ROLE_OF, String.class, organizationId, userId);
        return roles.isEmpty() ? Optional.empty() : Optional.of(WorkspaceRole.valueOf(roles.get(0)));
    }
}
