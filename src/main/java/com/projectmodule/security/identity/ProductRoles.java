package com.projectmodule.security.identity;

import com.projectmodule.account.domain.WorkspaceRole;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The {@code product_role} claim of a WorkEasy360 ID token (platform ADR-078) mapped to Easy Project's own role.
 *
 * <ul>
 *   <li>The claim is accepted only when it is a string matching {@code ^[a-z][a-z0-9_]{1,31}$}; anything else
 *       counts as absent.
 *   <li>{@code admin} is {@link WorkspaceRole#ADMIN}; {@code member} and {@code viewer} are
 *       {@link WorkspaceRole#MEMBER} (Easy Project has no read-only role).
 *   <li>An absent, malformed or unknown claim, {@code owner} and {@code super_admin} included, is the default
 *       role ({@code WORKEASY360_DEFAULT_ROLE}, normally {@code member}). Being the tenant's creator is decided by
 *       the membership store from who signed in first, never from a claim; {@code organization_roles} is never
 *       read. Easy Project has no platform-wide right (no staff or superuser flag) for a claim to reach.
 * </ul>
 */
public final class ProductRoles {

    /** The shape ADR-078 allows for {@code product_role}. */
    static final Pattern ACCEPTED = Pattern.compile("[a-z][a-z0-9_]{1,31}");

    /** {@code product_role} values Easy Project understands. Everything else is the default role. */
    private static final Map<String, WorkspaceRole> ROLES = Map.of(
            "admin", WorkspaceRole.ADMIN,
            "member", WorkspaceRole.MEMBER,
            "viewer", WorkspaceRole.MEMBER);

    public static final String DEFAULT_ROLE = "member";

    private final WorkspaceRole defaultRole;

    /** @param defaultRole {@code WORKEASY360_DEFAULT_ROLE}: one of the roles above; anything else is {@code member} */
    public ProductRoles(String defaultRole) {
        this.defaultRole = known(defaultRole).orElse(WorkspaceRole.MEMBER);
    }

    /** The role a person who is not the tenant's creator gets when their membership is created. */
    public WorkspaceRole forClaim(Object productRole) {
        return accepted(productRole).map(ROLES::get).orElse(defaultRole);
    }

    public WorkspaceRole defaultRole() {
        return defaultRole;
    }

    /** The claim when it has the allowed shape (whether or not Easy Project knows it), else empty. */
    public static Optional<String> accepted(Object productRole) {
        return productRole instanceof String value && ACCEPTED.matcher(value).matches()
                ? Optional.of(value) : Optional.empty();
    }

    /** A configured default role, when it names one Easy Project knows (case and surrounding space ignored). */
    public static Optional<WorkspaceRole> known(String configured) {
        if (configured == null || configured.isBlank()) {
            return Optional.of(WorkspaceRole.MEMBER);
        }
        return accepted(configured.strip().toLowerCase(Locale.ROOT)).map(ROLES::get);
    }
}
