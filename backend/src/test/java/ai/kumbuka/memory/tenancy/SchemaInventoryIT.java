/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.tenancy;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cold start: an empty database, and afterwards a service that runs.
 *
 * <p>This is the first acceptance criterion and it is also the one that is
 * easiest to fake. A suite that stages the schema and then asserts the schema
 * is there proves that its own setup ran. So nothing here is staged: the
 * container arrives with a migrating role, the provider's roles, the other
 * services' roles and the tenancy anchor, and everything asserted below was
 * created by the migration set during boot, in the order the service will do
 * it in production.
 *
 * <p>The start of the image on an empty database, its migration history, the
 * owner of its schema, the attributes of the migrator and the runtime role,
 * their ownership and their grants are measured by the conformance kit's
 * {@code ColdStartProbe}, {@code MigratorAttributeProbe},
 * {@code ServiceRoleConformanceProbe} and {@code ServiceRolePrivilegeProbe}
 * against the image. This class holds what only the service can name: its
 * tables, its policies, its trigger and the function behind it, every
 * migration file on disk applied, and the mapping of its entities. It holds
 * as well three statements about the database none of those probes makes:
 * the migrator carries {@code CREATEROLE}, the migrator owns every relation of
 * the schema, its indexes included, and every function in it, and the
 * schema's access list carries no entry for {@code PUBLIC}. Each is read from
 * the catalogue over the whole schema, never from a list of names here.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class SchemaInventoryIT {

    @Inject EntityManager em;

    /**
     * Every object the first acceptance criterion names: the schema, its
     * tables, a tenant policy on each of them, the trigger and the function
     * behind it.
     */
    @Test
    void flyway_creates_the_schema_its_tables_a_policy_on_each_and_the_guard()
            throws SQLException, IOException {
        try (Connection c = Db.asAdmin()) {
            assertThat(scalar(c, "SELECT count(*) FROM information_schema.schemata "
                + "WHERE schema_name = 'memory'"))
                .as("the service's named schema must exist after boot")
                .isEqualTo("1");

            assertThat(list(c, "SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = 'memory' AND table_type = 'BASE TABLE' "
                + "AND table_name <> 'flyway_schema_history' ORDER BY table_name"))
                .as("V1 the two tables of the model, V4 the digest's type selection, V10 "
                    + "the idempotency ledger, V11 the tag assignments. "
                    + "Listed exactly rather than by count: a table that appeared here "
                    + "without a migration naming it is a table nothing enumerated the "
                    + "privileges of")
                .containsExactly("content_relation", "digest_preference", "entry_tag",
                    "idempotency_key", "memory");

            assertThat(list(c, "SELECT polname FROM pg_policy p "
                + "JOIN pg_class cl ON cl.oid = p.polrelid "
                + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                + "WHERE n.nspname = 'memory' ORDER BY polname"))
                .as("one tenant policy per table — a table with row-level security "
                    + "enabled and no policy is closed rather than isolated, which is a "
                    + "service that cannot run. V4's table carries its own, on the same "
                    + "shape, because a new table without one would be exactly that. "
                    + "V5 adds a SECOND policy on that one table, permissive and "
                    + "FOR SELECT, which is how the platform's own row is readable by "
                    + "every tenant and writable by none — listed here so that the "
                    + "second policy is a stated part of the cold start rather than "
                    + "something a reader discovers in the catalogue")
                .containsExactly("content_relation_tenant_isolation",
                    "digest_preference_platform_default",
                    "digest_preference_tenant_isolation", "entry_tag_tenant_isolation",
                    "idempotency_key_tenant_isolation", "memory_tenant_isolation");

            assertThat(scalar(c, "SELECT count(*) FROM pg_trigger t "
                + "JOIN pg_class cl ON cl.oid = t.tgrelid "
                + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                + "WHERE n.nspname = 'memory' AND t.tgname = 'content_relation_acyclicity' "
                + "AND NOT t.tgisinternal"))
                .as("the acyclicity trigger must be attached")
                .isEqualTo("1");

            assertThat(scalar(c, "SELECT count(*) FROM pg_proc p "
                + "JOIN pg_namespace n ON n.oid = p.pronamespace "
                + "WHERE n.nspname = 'memory' "
                + "AND p.proname = 'content_relation_acyclic_supersedes'"))
                .as("and the function behind it must live in this schema rather than "
                    + "being left behind in another")
                .isEqualTo("1");

            // The expectation is counted from the migration directory rather
            // than written here as a number. A literal would have to be
            // maintained alongside every new migration, and the failure when
            // somebody forgets reads as "a migration did not apply" — which
            // sends the next reader looking at the database instead of at
            // this line. The two sources are genuinely different: one is the
            // files on disk, the other is what the database recorded running.
            long expected = countVersionedMigrationFiles();
            assertThat(expected)
                .as("the migration directory must have been found at all")
                .isPositive();

            // Only the versioned rows are counted. Flyway records its own
            // schema creation as an unversioned entry, and counting that as a
            // migration would make the assertion drift with the tool rather
            // than with the migration set.
            assertThat(scalar(c, "SELECT count(*) FROM memory.flyway_schema_history "
                + "WHERE success AND version IS NOT NULL"))
                .as("every versioned migration on disk must have applied successfully")
                .isEqualTo(String.valueOf(expected));

            assertThat(scalar(c, "SELECT max(version::int) FROM memory.flyway_schema_history "
                + "WHERE success AND version IS NOT NULL"))
                .as("and the schema must stand at the highest of them")
                .isEqualTo(String.valueOf(expected));
        }
    }

    /**
     * The other half of the first criterion: the application is up, and its
     * schema validation passed.
     *
     * <p>Hibernate runs {@code validate} at boot and refuses to start when a
     * mapped column is missing or carries another type. That this test class
     * is running at all is therefore already the evidence — but "already the
     * evidence" is the kind of claim that disappears the moment somebody
     * switches a setting. So the mapping is exercised: a query built by
     * Hibernate over each entity, which can only be built against the mapping
     * the validator accepted.
     */
    @Test
    void the_application_started_and_its_mapping_matches_the_schema() {
        assertThat(em.createQuery("SELECT count(m) FROM Memory m", Long.class).getSingleResult())
            .as("a query over the entry entity must be answerable — with the ORM's own "
                + "mapping, against the migrated schema")
            .isNotNegative();
        assertThat(em.createQuery("SELECT count(r) FROM ContentRelation r", Long.class)
                .getSingleResult())
            .as("and over the relation entity, which is the second half of the model")
            .isNotNegative();
    }

    /**
     * The migrator carries {@code CREATEROLE}.
     *
     * <p>It is the one privileged thing the migration set needs: V2 creates
     * the runtime role. Asserting it is what makes the absence of
     * {@code SUPERUSER} and {@code BYPASSRLS} on the migrator a deliberate
     * shape rather than an unprivileged role that happens to work.
     */
    @Test
    void the_migrator_carries_createrole() throws SQLException {
        try (Connection c = Db.asAdmin()) {
            assertThat(scalar(c, "SELECT rolcreaterole FROM pg_roles WHERE rolname = '"
                + SubstrateDatabaseResource.MIGRATOR_ROLE + "'"))
                .as("CREATEROLE is the one privileged attribute the migration set needs")
                .isEqualTo("t");
        }
    }

    /**
     * The migrator owns every relation of the schema, its indexes included,
     * and every function in it.
     *
     * <p>An owner can drop a policy and disable row-level security, and
     * {@code FORCE} does not stop it. An index is a relation and shows up in
     * {@code pg_class}; a function does not, so it is asked about in
     * {@code pg_proc}. Both questions run over the whole schema: an object a
     * later migration adds is asked about without this test naming it.
     */
    @Test
    void the_migrator_owns_every_relation_index_and_function_of_the_schema()
            throws SQLException {
        try (Connection c = Db.asAdmin()) {
            assertThat(scalar(c, """
                SELECT coalesce(string_agg(c.relname || ':' || pg_get_userbyid(c.relowner)
                                           || ':' || c.relkind::text, ', '), '')
                FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'memory'
                  AND c.relkind IN ('r','v','m','S','p','i','I')
                  AND pg_get_userbyid(c.relowner) <> '%s'
                """.formatted(SubstrateDatabaseResource.MIGRATOR_ROLE)))
                .as("the migrator creates and keeps every relation in this schema: every "
                    + "table, every index and the Flyway history table. An object handed "
                    + "to the runtime role would hand it that object's whole privilege set "
                    + "with no grant anywhere to show for it")
                .isEmpty();

            assertThat(scalar(c, "SELECT count(*) FROM pg_class c "
                + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE n.nspname = 'memory' AND c.relkind IN ('i','I')"))
                .as("the schema carries indexes at all, so that the ownership above "
                    + "covers some rather than none")
                .isNotEqualTo("0");

            assertThat(scalar(c, """
                SELECT coalesce(string_agg(p.proname || ':' || pg_get_userbyid(p.proowner),
                                           ', '), '')
                FROM pg_proc p
                JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE n.nspname = 'memory'
                  AND pg_get_userbyid(p.proowner) <> '%s'
                """.formatted(SubstrateDatabaseResource.MIGRATOR_ROLE)))
                .as("and every function in it, which a relation-only query misses")
                .isEmpty();

            assertThat(scalar(c, "SELECT count(*) FROM pg_proc p "
                + "JOIN pg_namespace n ON n.oid = p.pronamespace "
                + "WHERE n.nspname = 'memory'"))
                .as("the schema carries a function at all, so that the ownership above "
                    + "covers one rather than none")
                .isNotEqualTo("0");
        }
    }

    /**
     * The schema's access list carries no entry for {@code PUBLIC}.
     *
     * <p>An untouched schema carries a null access list, which reads as the
     * default, and the default grants {@code PUBLIC} nothing on a schema. V1
     * revokes from {@code PUBLIC} explicitly anyway, which materialises the
     * list. What must not appear is an entry granting {@code PUBLIC}
     * something; and the list must carry entries at all, or the absence is an
     * unread column rather than an absence.
     */
    @Test
    void the_schema_grants_nothing_to_public() throws SQLException {
        try (Connection c = Db.asAdmin()) {
            // An access-list item reads `grantee=privileges/grantor`, and the
            // grantee of a PUBLIC grant is the empty string, so a PUBLIC item
            // is one whose text begins with '='.
            assertThat(scalar(c, "SELECT coalesce(string_agg(acl::text, ', '), '') "
                + "FROM pg_namespace n, unnest(n.nspacl) acl "
                + "WHERE n.nspname = 'memory' AND acl::text LIKE '=%'"))
                .as("no entry for PUBLIC: PUBLIC is every role in the cluster, including "
                    + "ones created later, so a privilege granted to it is one this "
                    + "schema can never take back by naming somebody")
                .isEmpty();

            assertThat(scalar(c, "SELECT coalesce(string_agg(acl::text, ', '), '') "
                + "FROM pg_namespace n, unnest(n.nspacl) acl WHERE n.nspname = 'memory'"))
                .as("the access list carries the entries the chain writes: the migrator "
                    + "as owner, and the runtime role's USAGE")
                .contains(SubstrateDatabaseResource.MIGRATOR_ROLE + "=")
                .contains(SubstrateDatabaseResource.SERVICE_ROLE + "=U");
        }
    }

    /**
     * Counts {@code V<n>__*.sql} files in the migration directory.
     *
     * <p>Deliberately not a constant: this is the one number in the test that
     * would otherwise need editing every time a migration is added, and the
     * edit that gets forgotten produces a failure describing the wrong thing.
     */
    private static long countVersionedMigrationFiles() throws IOException {
        Path dir = Files.isDirectory(Paths.get("src/main/resources/db/migration"))
            ? Paths.get("src/main/resources/db/migration")
            : Paths.get("backend/src/main/resources/db/migration");
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(f -> f.getFileName().toString())
                .filter(n -> n.matches("V\\d+__.*\\.sql"))
                .count();
        }
    }

    private static String scalar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static List<String> list(Connection c, String sql) throws SQLException {
        List<String> out = new java.util.ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
