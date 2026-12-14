/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.tenancy;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Boots the database the probes actually need: a real PostgreSQL, with the
 * real role shape the service runs under.
 *
 * <p><strong>Why not DevServices.</strong> A development datasource connects
 * as a superuser, and a superuser bypasses row-level security
 * unconditionally. Every isolation assertion made against it passes whether
 * the policies exist or not, so the suite would be green on a schema with the
 * security removed. The one thing this service most needs to prove is the one
 * thing that setup cannot prove.
 *
 * <p>So the container is started here and the roles are kept apart:
 *
 * <ul>
 *   <li><b>the administrator</b> — the container's own superuser. It stages
 *       the other roles and the neighbour, and the service never uses it.</li>
 *   <li><b>the migrator</b> — CREATEROLE, and deliberately nothing more.
 *       Creating the service role is the one privileged act the migration set
 *       performs; superuser would additionally hand it BYPASSRLS and make its
 *       DML untestable. It is also the OWNER of this schema and of everything
 *       in it, the Flyway history table included.</li>
 *   <li><b>the service role</b> — created by the migration itself, so the
 *       cold start is exercised rather than staged. Neither superuser nor
 *       BYPASSRLS, and the owner of nothing. It reaches its own tables through
 *       the privileges V2 enumerates, which is what lets a probe ask whether
 *       it holds TRUNCATE and get a meaningful answer.</li>
 *   <li><b>the provider role and the provider's reader</b> — created here,
 *       the reader carrying BYPASSRLS, neither holding any grant on this
 *       service's schema. They are the operator boundary's counterparties, and
 *       BYPASSRLS is the point: a role that bypasses every policy still cannot
 *       reach a schema it holds no USAGE on, which is what makes the boundary a
 *       missing privilege rather than a filter.</li>
 *   <li><b>the three other services' roles</b> — created here, holding
 *       nothing here. The boundary between two services is the same absence as
 *       the boundary to the operator, and it is asserted for each of them by
 *       name rather than assumed to follow.</li>
 * </ul>
 *
 * <p>The tenancy anchor is staged as well — the platform's base tables, its
 * schema, and the one view this service is allowed to read. It is a stand-in
 * and not a dependency: building a real one here would import exactly the
 * coupling the architecture forbids. The base table {@code public.scope} then
 * doubles as the neighbour the service must NOT be able to read, which is a
 * sharper case than an invented table would be — it is the very table the
 * permitted view reads on its behalf.
 */
public class SubstrateDatabaseResource implements QuarkusTestResourceLifecycleManager {

    /** Production major. Chosen over the newest so the gate tests what runs. */
    public static final String POSTGRES_IMAGE = "postgres:16";

    /**
     * The migrating role. CREATEROLE, and deliberately NOT a superuser.
     *
     * <p>A migrator needs exactly one privilege the service does not have —
     * the right to create the service's role — and CREATEROLE is that
     * privilege. Giving it superuser instead would hand it BYPASSRLS as a
     * side effect, and a migration that bypasses row-level security is one
     * whose DML cannot be observed failing when it forgets the tenant
     * binding.
     *
     * <p>It is also the OWNER of this schema and of everything in it. An
     * owner can drop a policy and disable row-level security, which is
     * precisely why that role is not the one the service connects as.
     */
    public static final String MIGRATOR_ROLE = "kumbuka_memory_migrator";
    public static final String MIGRATOR_PASSWORD = "test-only-migrator-password";

    /** The service role. Created by V2 — NOT staged here, so the cold start is real. */
    public static final String SERVICE_ROLE = "kumbuka_memory";
    public static final String SERVICE_PASSWORD = "change-me-kumbuka-memory";

    /** The provider role. Deliberately ungranted on this schema. */
    public static final String PROVIDER_ROLE = "kumbuka_operator";
    public static final String PROVIDER_PASSWORD = "test-only-operator-password";

    /** The provider's read-only role. Deliberately BYPASSRLS, deliberately ungranted. */
    public static final String OPS_READER_ROLE = "kumbuka_ops_reader";
    public static final String OPS_READER_PASSWORD = "test-only-ops-reader-password";

    /**
     * The other services' roles. They exist so that the absence of any
     * privilege of theirs on this schema is asserted against real roles rather
     * than against names that resolve to nothing.
     */
    public static final List<String> OTHER_SERVICE_ROLES =
        List.of("kumbuka_dispatch", "kumbuka_worklist", "kumbuka_logbook");

    /**
     * The neighbouring object this service must not reach: a base table of the
     * tenancy anchor. The permitted view reads it on the service's behalf, and
     * that is the whole design — so a direct read of it succeeding would mean
     * the read contract had been bypassed rather than consumed.
     */
    public static final String NEIGHBOUR_SCHEMA = "public";
    public static final String NEIGHBOUR_TABLE = "scope";

    /**
     * The platform's role, and the read contract it publishes.
     *
     * <p>The directory view is owned by this role rather than by the container
     * superuser, which is what a deployment's owner-normalisation sweep
     * arranges. The distinction is load-bearing: a view without
     * {@code security_invoker} reads its base tables with its OWNER's
     * privileges, so a superuser-owned view is exempt from
     * {@code FORCE ROW LEVEL SECURITY} — and the failure is silent, because
     * the view returns rows and raises nothing.
     */
    public static final String PLATFORM_ROLE = "kumbuka";
    public static final String PLATFORM_SCHEMA = "platform";
    public static final String DIRECTORY_VIEW = "scope_access";

    /**
     * The platform's tag vocabulary: the base table, which the service may
     * not read, and the view it reads instead (the contract built in
     * kumbuka-server, staged here so that the suite runs before that release).
     */
    public static final String TAG_TABLE = "tag";
    public static final String TAG_VIEW = "tag_access";

    /**
     * The vocabulary every tag probe reads against. In the probe scope of
     * tenant A: two tags in force and one withdrawn. In the scope of tenant B:
     * a tag with the same token as one of A's, which no call of A may reach,
     * and one of B's own.
     */
    public static final String TAG_COMPONENT = "component:memory";
    public static final String TAG_RELEASE = "release:v1";
    public static final String TAG_RETIRED = "legacy";
    public static final String TAG_OTHER_TENANT = "beta-only";

    public static final String TAG_COMPONENT_ID = "00000000-0000-0000-0000-0000000000a1";
    public static final String TAG_RELEASE_ID = "00000000-0000-0000-0000-0000000000a2";
    public static final String TAG_RETIRED_ID = "00000000-0000-0000-0000-0000000000a3";
    public static final String OTHER_TENANT_COMPONENT_ID = "00000000-0000-0000-0000-0000000000b1";
    public static final String OTHER_TENANT_TAG_ID = "00000000-0000-0000-0000-0000000000b2";

    /**
     * The population every probe in this suite reads against.
     *
     * <p>One of each scope kind the contract publishes, plus a locked project
     * scope, plus a second tenant that no query under {@link #TENANT_ID} may
     * ever return. Three subjects: the ordinary member, a second member of the
     * same tenant (which is what makes a private entry's owner check
     * falsifiable), and a muted member (which is what makes the missing write
     * right reachable at all).
     *
     * <p>Fixed values rather than random ones, so that a value in a failure
     * message can be recognised and matched to the configuration.
     */
    public static final String PROBE_SCOPE_SLUG   = "probe-scope";
    public static final String LOCKED_SCOPE_SLUG  = "locked-scope";
    public static final String PRIVATE_SCOPE_SLUG = "private";
    public static final String GLOBAL_SCOPE_SLUG  = "global";
    public static final String OTHER_TENANT_SCOPE_SLUG = "beta-project";

    public static final String PROBE_SUBJECT  = "probe-subject";
    public static final String SECOND_SUBJECT = "second-subject";
    public static final String MUTED_SUBJECT  = "muted-subject";
    public static final String OTHER_TENANT_SUBJECT = "carol-subject";

    public static final String TENANT_ID = "00000000-0000-0000-0000-000000000001";
    public static final String OTHER_TENANT_ID = "00000000-0000-0000-0000-000000000002";

    public static final String SCOPE_ID         = "00000000-0000-0000-0000-000000000010";
    public static final String LOCKED_SCOPE_ID  = "00000000-0000-0000-0000-000000000011";
    public static final String PRIVATE_SCOPE_ID = "00000000-0000-0000-0000-000000000012";
    public static final String GLOBAL_SCOPE_ID  = "00000000-0000-0000-0000-000000000013";
    public static final String OTHER_TENANT_SCOPE_ID =
        "00000000-0000-0000-0000-000000000020";

    private static PostgreSQLContainer<?> postgres;

    @Override
    public Map<String, String> start() {
        postgres = new PostgreSQLContainer<>(POSTGRES_IMAGE)
            .withDatabaseName("kumbuka")
            .withUsername("postgres_admin")
            .withPassword("test-only-admin-password");
        postgres.start();

        seedRolesAndAnchor();

        Map<String, String> cfg = new HashMap<>();

        // The runtime connection: the service's own role, created by V2.
        cfg.put("quarkus.datasource.jdbc.url", postgres.getJdbcUrl());
        cfg.put("quarkus.datasource.username", SERVICE_ROLE);
        cfg.put("quarkus.datasource.password", SERVICE_PASSWORD);

        // The migrating connection: CREATEROLE, and nothing more than that.
        cfg.put("quarkus.flyway.jdbc-url", postgres.getJdbcUrl());
        cfg.put("quarkus.flyway.username", MIGRATOR_ROLE);
        cfg.put("quarkus.flyway.password", MIGRATOR_PASSWORD);

        // Raw-JDBC coordinates for the probes, which open their own
        // connections under each role to see what that role can actually do.
        cfg.put("test.db.url", postgres.getJdbcUrl());
        cfg.put("test.db.admin.username", postgres.getUsername());
        cfg.put("test.db.admin.password", postgres.getPassword());

        return cfg;
    }

    /**
     * Creates what the migration must not create: the migrating role, the
     * provider's two roles, the other services' roles, and the tenancy anchor
     * with its published view.
     *
     * <p>None of it belongs in this service's migration set. The provider's
     * roles are the platform's, and a service that created its own counterparty
     * could quietly grant it something. The anchor is another service's schema,
     * and building it here would mean this service creates the contract it
     * consumes — a consumer that can create its own contract can widen it.
     */
    private void seedRolesAndAnchor() {
        try (Connection c = adminConnection(); Statement s = c.createStatement()) {
            // The migrator. CREATEROLE lets it create the service role in V2;
            // NOSUPERUSER NOBYPASSRLS mean its own DML is subject to the
            // policies, which is what makes a forgotten tenant binding in a
            // migration observable instead of accidentally harmless.
            createRole(s, MIGRATOR_ROLE, "LOGIN CREATEROLE NOSUPERUSER NOBYPASSRLS PASSWORD '"
                + MIGRATOR_PASSWORD + "'");
            s.execute("GRANT CREATE ON DATABASE " + postgres.getDatabaseName()
                + " TO " + MIGRATOR_ROLE);

            createRole(s, PROVIDER_ROLE, "LOGIN PASSWORD '" + PROVIDER_PASSWORD + "'");
            createRole(s, OPS_READER_ROLE, "LOGIN BYPASSRLS PASSWORD '"
                + OPS_READER_PASSWORD + "'");
            for (String role : OTHER_SERVICE_ROLES) {
                createRole(s, role, "LOGIN PASSWORD 'test-only-" + role + "-password'");
            }

            stagePlatformDirectory(s);
        } catch (SQLException e) {
            throw new IllegalStateException("failed to stage the roles and the anchor", e);
        }
    }

    private static void createRole(Statement s, String role, String attributes)
            throws SQLException {
        s.execute("""
            DO $$ BEGIN
                IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '%s') THEN
                    CREATE ROLE %s %s;
                END IF;
            END $$;
            """.formatted(role, role, attributes));
    }

    /**
     * Reconstructs the platform's published read contract, as a deployment
     * has it: base tables under FORCE row-level security, a view over them in
     * its own schema, and the consuming role holding SELECT on the view and
     * nothing else.
     */
    private void stagePlatformDirectory(Statement s) throws SQLException {
        createRole(s, PLATFORM_ROLE, "NOSUPERUSER NOBYPASSRLS");

        // The base tables as `kumbuka-server` v0.10.0 has them after V24: the
        // scope's content lock and its author, and the member's mute. The
        // shape is reconstructed rather than imported — building the core's
        // chain here would be the coupling the architecture forbids — and it
        // is reconstructed COLUMN FOR COLUMN, because a substrate publishing
        // a column the core does not have would let a probe pass against a
        // contract no deployment offers.
        //
        // The one deviation is the schema the base tables sit in: `public`
        // here, `platform` there since V23. That is this substrate's own
        // arrangement and predates the contract; nothing in the published
        // shape depends on it.
        s.execute("""
            CREATE TABLE IF NOT EXISTS public.scope (
                id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id uuid NOT NULL,
                slug text NOT NULL,
                kind text NOT NULL,
                archived boolean NOT NULL DEFAULT false,
                locked boolean NOT NULL DEFAULT false,
                created_by text)
            """);
        s.execute("""
            CREATE TABLE IF NOT EXISTS public.user_account (
                id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id uuid NOT NULL,
                subject text NOT NULL,
                status text NOT NULL DEFAULT 'active',
                muted boolean NOT NULL DEFAULT false)
            """);

        for (String table : new String[] {"scope", "user_account"}) {
            s.execute("ALTER TABLE public." + table + " ENABLE ROW LEVEL SECURITY");
            s.execute("ALTER TABLE public." + table + " FORCE  ROW LEVEL SECURITY");
            s.execute("DROP POLICY IF EXISTS " + table + "_tenant_isolation ON public." + table);
            s.execute("CREATE POLICY " + table + "_tenant_isolation ON public." + table
                + " USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
                + " WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)");
        }

        s.execute("CREATE SCHEMA IF NOT EXISTS " + PLATFORM_SCHEMA);
        s.execute("REVOKE ALL ON SCHEMA " + PLATFORM_SCHEMA + " FROM PUBLIC");

        // The V24 form of the contract, predicate for predicate as the core
        // publishes it: seven columns, no kind filter, `can_write` derived
        // rather than stored, and the author clause that binds a private scope
        // to its author where one is recorded without blanking out the
        // autorless per-tenant one.
        //
        // Measured against the core's own chain V1..V24 on 2026-09-21, as the
        // role kumbuka_memory: the column list is
        // scope_id,tenant_id,slug,archived,kind,locked,can_write; all three
        // kinds are answered; the private scope appears once per tenant and
        // therefore for every active member; a muted member keeps can_write on
        // the private scope and loses it everywhere else; and a scope of
        // another tenant answers no rows.
        s.execute("""
            CREATE OR REPLACE VIEW platform.scope_access AS
                SELECT s.id        AS scope_id,
                       s.tenant_id AS tenant_id,
                       s.slug      AS slug,
                       s.archived  AS archived,
                       s.kind      AS kind,
                       s.locked    AS locked,
                       (NOT s.locked AND (s.kind = 'private' OR NOT ua.muted)) AS can_write
                FROM public.scope s
                JOIN public.user_account ua ON ua.tenant_id = s.tenant_id
                WHERE s.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
                  AND ua.subject  = NULLIF(current_setting('app.subject',   true), '')
                  AND ua.status   = 'active'
                  AND (s.kind <> 'private'
                       OR s.created_by IS NULL
                       OR s.created_by = NULLIF(current_setting('app.subject', true), ''))
            """);

        stageTagVocabulary(s);

        // The owner-normalisation sweep, in the one respect this suite cares
        // about: the view must not be owned by a superuser.
        s.execute("ALTER TABLE public.scope        OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER TABLE public.user_account OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER VIEW  platform.scope_access OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER TABLE platform.tag        OWNER TO " + PLATFORM_ROLE);
        s.execute("ALTER VIEW  platform.tag_access OWNER TO " + PLATFORM_ROLE);

        // The grants are NOT issued here, and the omission is deliberate. The
        // service's own migration creates its role during boot, which is after
        // this runs — and in a deployment the platform grants to a role it
        // already knows about, in its own migration. PlatformFixture issues
        // them once the role exists, which is also the order a deployment has.

        // Tenant A: four scopes, one of each kind plus a locked one, and three
        // members — the ordinary one, a second one, and a muted one.
        s.execute("SELECT set_config('app.tenant_id', '" + TENANT_ID + "', false)");
        stageScope(s, SCOPE_ID,         PROBE_SCOPE_SLUG,   "project", false);
        stageScope(s, LOCKED_SCOPE_ID,  LOCKED_SCOPE_SLUG,  "project", true);
        stageScope(s, PRIVATE_SCOPE_ID, PRIVATE_SCOPE_SLUG, "private", false);
        stageScope(s, GLOBAL_SCOPE_ID,  GLOBAL_SCOPE_SLUG,  "global",  false);
        stageMember(s, PROBE_SUBJECT,  false);
        stageMember(s, SECOND_SUBJECT, false);
        stageMember(s, MUTED_SUBJECT,  true);

        // Tenant B: the rows no query under tenant A may ever return. They are
        // a second estate in the same database, which is the only arrangement
        // in which the tenant boundary is a claim rather than an assumption.
        s.execute("SELECT set_config('app.tenant_id', '" + OTHER_TENANT_ID + "', false)");
        stageScope(s, OTHER_TENANT_SCOPE_ID, OTHER_TENANT_SCOPE_SLUG, "project", false);
        stageMember(s, OTHER_TENANT_SUBJECT, false);
        s.execute("RESET app.tenant_id");

        // The vocabulary, after the scopes it is declared in.
        stageTag(s, TAG_COMPONENT_ID, TENANT_ID, SCOPE_ID, TAG_COMPONENT, "declared");
        stageTag(s, TAG_RELEASE_ID, TENANT_ID, SCOPE_ID, TAG_RELEASE, "declared");
        stageTag(s, TAG_RETIRED_ID, TENANT_ID, SCOPE_ID, TAG_RETIRED, "withdrawn");
        stageTag(s, OTHER_TENANT_COMPONENT_ID, OTHER_TENANT_ID, OTHER_TENANT_SCOPE_ID,
            TAG_COMPONENT, "declared");
        stageTag(s, OTHER_TENANT_TAG_ID, OTHER_TENANT_ID, OTHER_TENANT_SCOPE_ID,
            TAG_OTHER_TENANT, "declared");
    }

    /**
     * The tag vocabulary as the platform contract has it: the base table
     * {@code platform.tag} under row-level security, and the view
     * {@code platform.tag_access} over it, joined to {@code platform.scope_access}
     * by scope, so that it answers only tags of scopes the bound tenant and
     * subject may see.
     *
     * <p>Reconstructed column for column from the contract, for the reason the
     * scope table is: a substrate publishing a column the platform does not
     * have would let a probe pass against a contract no deployment offers. The
     * reference to the scope points at {@code public.scope}, where this
     * substrate keeps its base tables.
     *
     * <p>The grant to the service role is not issued here but by
     * {@code PlatformFixture}, once the role exists, as for the scope view.
     */
    private static void stageTagVocabulary(Statement s) throws SQLException {
        // The platform's role reaches its own schema. The foreign key from the
        // tag to its scope is checked as the owner of platform.tag, and that
        // check needs USAGE on the schema the table sits in: without it a
        // scope cannot be deleted at all (measured with the service's former cursor guard).
        s.execute("GRANT USAGE ON SCHEMA " + PLATFORM_SCHEMA + " TO " + PLATFORM_ROLE);
        s.execute("""
            CREATE TABLE IF NOT EXISTS platform.tag (
                id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id    uuid NOT NULL,
                scope_id     uuid NOT NULL REFERENCES public.scope (id) ON DELETE CASCADE,
                token        text NOT NULL CHECK (token ~ '^[a-z0-9][a-z0-9:-]{0,62}$'),
                description  text NULL,
                status       text NOT NULL DEFAULT 'declared'
                             CHECK (status IN ('declared', 'withdrawn')),
                created_by   text NOT NULL,
                created_at   timestamptz NOT NULL DEFAULT now(),
                withdrawn_at timestamptz NULL,
                UNIQUE (scope_id, token),
                CONSTRAINT tag_description_length CHECK (char_length(description) <= 500))
            """);
        s.execute("ALTER TABLE platform.tag ENABLE ROW LEVEL SECURITY");
        s.execute("ALTER TABLE platform.tag FORCE  ROW LEVEL SECURITY");
        s.execute("DROP POLICY IF EXISTS tag_tenant_isolation ON platform.tag");
        s.execute("CREATE POLICY tag_tenant_isolation ON platform.tag"
            + " USING      (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
            + " WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)");
        s.execute("""
            CREATE OR REPLACE VIEW platform.tag_access AS
                SELECT t.id          AS tag_id,
                       t.scope_id    AS scope_id,
                       t.token       AS token,
                       t.description AS description,
                       t.status      AS status
                FROM platform.tag t
                JOIN platform.scope_access sa ON sa.scope_id = t.scope_id
            """);
    }

    /** One tag of the vocabulary, written as the superuser under its own tenant. */
    private static void stageTag(Statement s, String id, String tenant, String scope,
                                 String token, String status) throws SQLException {
        s.execute("INSERT INTO platform.tag (id, tenant_id, scope_id, token, status, created_by, "
            + "withdrawn_at) SELECT '" + id + "', '" + tenant + "', '" + scope + "', '" + token
            + "', '" + status + "', 'platform-admin', "
            + ("withdrawn".equals(status) ? "now()" : "NULL") + " "
            + "WHERE NOT EXISTS (SELECT 1 FROM platform.tag WHERE id = '" + id + "')");
    }

    /** One scope of the bound tenant. Autorless, as a fresh chain produces them. */
    private static void stageScope(Statement s, String id, String slug, String kind,
                                   boolean locked) throws SQLException {
        s.execute("INSERT INTO public.scope (id, tenant_id, slug, kind, locked) "
            + "SELECT '" + id + "', NULLIF(current_setting('app.tenant_id', true), '')::uuid, '"
            + slug + "', '" + kind + "', " + locked + " "
            + "WHERE NOT EXISTS (SELECT 1 FROM public.scope WHERE id = '" + id + "')");
    }

    /** One active member of the bound tenant. */
    private static void stageMember(Statement s, String subject, boolean muted)
            throws SQLException {
        s.execute("INSERT INTO public.user_account (tenant_id, subject, muted) "
            + "SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid, '"
            + subject + "', " + muted + " "
            + "WHERE NOT EXISTS (SELECT 1 FROM public.user_account "
            + "WHERE subject = '" + subject + "')");
    }

    private Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    @Override
    public void stop() {
        if (postgres != null) {
            postgres.stop();
            postgres = null;
        }
    }
}
