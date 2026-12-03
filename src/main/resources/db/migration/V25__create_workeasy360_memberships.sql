-- WorkEasy360 Unified Account: one Easy Project tenant per WorkEasy360 organization, and each person's role in it.
--
-- A WorkEasy360 sign-in is pinned to the token's organization_id, which is the OrganizationId every domain row of
-- that tenant carries. workeasy360_tenants records that the tenant exists and who created it: the first person
-- to sign in for the organization. Two first sign-ins at once both insert; the primary key lets exactly one
-- win (ON CONFLICT DO NOTHING), and only that person is the creator.
--
-- workeasy360_memberships is a person's role in that tenant (platform ADR-078). The role is decided once, when
-- the membership is created, and is not re-synced at later sign-ins:
--   - the tenant's creator is ADMIN, whatever the token says;
--   - everyone else gets the role their ID token's product_role maps to (admin -> ADMIN; member and viewer ->
--     MEMBER), or WORKEASY360_DEFAULT_ROLE when the claim is absent, malformed or unknown. A claim can never
--     make anyone the creator, and organization_roles is never read.
--
-- Additive only: nothing existing is changed, so an older version of the application still starts.

CREATE TABLE workeasy360_tenants (
    organization_id  uuid         NOT NULL,
    created_by       uuid         NOT NULL,
    created_at       timestamptz  NOT NULL,

    CONSTRAINT pk_workeasy360_tenants PRIMARY KEY (organization_id)
);

CREATE TABLE workeasy360_memberships (
    organization_id  uuid         NOT NULL,
    user_id          uuid         NOT NULL,
    workspace_role   varchar(16)  NOT NULL,
    product_role     varchar(32),
    created_at       timestamptz  NOT NULL,

    CONSTRAINT pk_workeasy360_memberships PRIMARY KEY (organization_id, user_id),
    CONSTRAINT fk_workeasy360_memberships_tenant FOREIGN KEY (organization_id)
        REFERENCES workeasy360_tenants (organization_id),
    CONSTRAINT ck_workeasy360_memberships_role CHECK (workspace_role IN ('ADMIN', 'MEMBER'))
);

COMMENT ON TABLE workeasy360_tenants IS
    'The Easy Project tenant of a WorkEasy360 organization, created at the first sign-in for it.';
COMMENT ON COLUMN workeasy360_tenants.created_by IS
    'The internal user id of the person whose sign-in created the tenant. Only this person is made ADMIN regardless of the token.';
COMMENT ON TABLE workeasy360_memberships IS
    'A person''s Easy Project role in a WorkEasy360 organization, set when the membership is created and not re-synced.';
COMMENT ON COLUMN workeasy360_memberships.product_role IS
    'The product_role claim accepted at creation (^[a-z][a-z0-9_]{1,31}$), kept for audit; null when absent or malformed.';
