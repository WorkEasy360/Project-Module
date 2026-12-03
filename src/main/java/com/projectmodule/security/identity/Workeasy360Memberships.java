package com.projectmodule.security.identity;

import com.projectmodule.account.domain.WorkspaceRole;
import java.util.Optional;
import java.util.UUID;

/**
 * The Easy Project tenant of each WorkEasy360 organization and each person's role in it
 * ({@code V25__create_workeasy360_memberships.sql}).
 */
public interface Workeasy360Memberships {

    /**
     * The person's role in the organization's tenant. On the first sign-in for the organization the tenant is
     * created and this person, its creator, is {@link WorkspaceRole#ADMIN}. On a person's first sign-in to an
     * existing tenant the membership is created with {@code roleIfNew}. After that the stored role is returned
     * unchanged: it is not re-synced from later tokens.
     *
     * @param roleIfNew   the role from the token's {@code product_role} (or the default role)
     * @param productRole the accepted {@code product_role} claim, kept for audit; may be null
     */
    WorkspaceRole join(UUID organizationId, UUID userId, WorkspaceRole roleIfNew, String productRole);

    /** The person's stored role in the organization's tenant, if they have signed in to it. */
    Optional<WorkspaceRole> roleOf(UUID organizationId, UUID userId);
}
