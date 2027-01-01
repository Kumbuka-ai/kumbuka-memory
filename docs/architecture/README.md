<!--
Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->

# Architecture of kumbuka-memory

This document describes the memory service as its code stands in this
repository. Every statement names its source: a path in this repository, in
parentheses, or a public document. Paths of Java classes are given below
`backend/src/main/java/ai/kumbuka/memory/` as `<package>/<Class>.java`;
paths of migrations below `backend/src/main/resources/db/migration/`; paths of
tests below `backend/src/test/java/ai/kumbuka/memory/`. The diagrams are
rendered from [workspace.dsl](workspace.dsl) and are never edited by hand.

## Purpose and state

The service holds what a team has settled as **entries**: constraints,
decisions, conventions, glossary terms, status notes and open questions
(`domain/EntryType.java`), each of at most 1,500 characters
(`domain/MemoryService.java`, `CONTENT_LIMIT`; `V1__init.sql`, check
`memory_content_len`). An entry lives in a scope at the address
`memory://<scope>/<selector>/<id>`: its key, split at the first dot, gives the
selector before the dot and the id after it (`domain/EntryAddress.java`;
`V6__listing_order_and_selector.sql`, generated column `selector`). Its author
is the subject of the caller's token and is never an argument of a call
(`surface/CallerActor.java`; `application.properties`,
`quarkus.oidc.token.principal-claim=sub`).

What is built at this commit:

- **Eight verbs** -- `create`, `read`, `update`, `withdraw`, `query`,
  `digest`, `tag_attach`, `tag_detach` -- declared once
  (`surface/AssistantVerb.java`, `surface/SurfaceDeclaration.java`) and
  served on REST and on MCP through one entry (`surface/VerbSurface.java`).
- **Private entries.** In a private scope every read carries the predicate
  "not private, or written by the caller", so a private entry is visible to its
  author alone (`repository/MemoryRepository.java`, `VISIBLE`); two authors may
  hold the same private key side by side (`V1__init.sql`, index
  `uq_memory_private_key`).
- **The digest** of a scope: every entry in force of the selected types, whole,
  with a count and a token estimate for each of the six types; nothing is cut
  (`domain/DigestService.java`, `domain/DigestView.java`). Which types are
  selected is state in the database, not an argument a caller has to repeat; a
  call may override it for one answer (`V4__digest_preference.sql`,
  `repository/DigestPreferenceRepository.java`).
- **Paged listings** with a cursor, in key order or creation order, optionally
  narrowed to a selector, a type, a text or a tag (`domain/PageRequest.java`,
  `domain/PageCursor.java`, `domain/QueryFilter.java`); a page holds 50 entries
  by default and at most 200 (`domain/PageRequest.java`, `DEFAULT_PAGE_SIZE`,
  `MAX_PAGE_SIZE`).
- **Tags** from the vocabulary the platform declares for a scope, attached to
  and detached from entries (`domain/MemoryService.java`, `tagAttach`,
  `tagDetach`; `V11__entry_tag.sql`).
- **Optimistic concurrency** through a conflict token, and an idempotency key
  on `create` remembered for 24 hours (`domain/Memory.java`;
  `domain/SpentKey.java`, `REMEMBERED_FOR`; `V10__idempotency_keys.sql`).
- **Three extension points**, interfaces with one default each that a build
  composing this service may replace (see [Interfaces](#interfaces)).

This is the community edition. A withdrawal deletes the entry and frees its
address (`domain/HardDeleteWithdrawal.java`); permissions come from a fixed
mapping of realm roles, tenant-wide, with no role per scope
(`platform/SystemRoles.java`,
[docs/roles-and-permissions.md](../roles-and-permissions.md), section 6). Each
deployment serves one configured tenant (`tenancy/ConfiguredTenantResolver.java`).

The service holds no scope table of its own: scopes and tags are the
platform's, read through two views (`platform/ScopeDirectory.java`,
`platform/TagDirectory.java`, `repository/ScopeAccessRepository.java`,
`repository/TagAccessRepository.java`). The table `content_relation` stands in
the store with its acyclicity trigger (`V1__init.sql`), is mapped
(`domain/ContentRelation.java`), and is read and written by no call: no main
source but that entity and a comment names it (`backend/src/main/java`,
searched for `ContentRelation` and `content_relation`).

## Context

![Context](diagrams/context.svg)

| Neighbour | What it does with the service | Protocol | Source |
|---|---|---|---|
| Person | reads and curates the entries of a scope, through a console, a router or a program | REST, JSON | `adapter/rest/EntryResource.java` |
| Assistant or agent | reads and writes entries as the tools `memory_<verb>` | MCP (JSON-RPC 2.0), or REST with the header `Kumbuka-Surface: assistant` | `adapter/mcp/McpAdapter.java`, `adapter/rest/SurfaceHeaderFilter.java` |
| Operator | configures and starts the image, rotates the placeholder password of the runtime role, changes the digest selection of a scope in the database | environment variables; `psql` | `backend/src/main/resources/application.properties`, `V2__service_role.sql`, `V4__digest_preference.sql` (header: no verb writes the table) |
| OIDC issuer | issues the bearer tokens of the tenant realm; the service checks issuer and audience and takes the subject as principal | OIDC | `application.properties` (`quarkus.oidc.*`) |
| kumbuka-server | publishes the views `platform.scope_access` and `platform.tag_access` in the database the service shares; the service holds `SELECT` on them and nothing else of the platform | SQL over JDBC | `repository/ScopeAccessRepository.java`, `repository/TagAccessRepository.java`, `backend/src/test/resources/kumbuka-guards-probe.yaml` (`database.grants`), `backend/pom.xml` (execution `unpack-platform-chain`, which unpacks the platform's migration chain of kumbuka-server for the probe database) |

The permission check itself is not written in this service: it is the open
security contract and its Quarkus binding, the libraries
`ai.kumbuka:kumbuka-security-contract` and `ai.kumbuka:kumbuka-security-quarkus`
in version 0.14.1 (`backend/pom.xml`, `kumbuka-security.version`), which run
inside the service's process; how they are embedded is
[docs/permission-check.md](../permission-check.md).

Beyond the token check, in which the OIDC extension of Quarkus fetches the
issuer's metadata and keys, the service calls no other service over HTTP and
emits or consumes no events: `backend/pom.xml` carries no messaging extension
and no REST client, and no main source names an HTTP client, a queue or a
broker (`backend/src/main` and `backend/pom.xml`, searched for `RestClient`,
`rest-client`, `java.net.http`, `HttpClient`, `kafka`, `amqp`, `rabbit`, `jms`,
`reactive-messaging`, `@Incoming`, `@Outgoing` and `pg_notify`).

## Container

![Containers](diagrams/container.svg)

| Container | What it is | Source |
|---|---|---|
| kumbuka-memory | one Quarkus 3.33 application on Java 21, shipped as the container image `ghcr.io/kumbuka-ai/kumbuka-memory` on `eclipse-temurin:21-jre-alpine`, listening on port 8080, running as user 1000 | `backend/pom.xml` (`quarkus.platform.version`), `backend/Dockerfile`, `.github/workflows/release.yml` |
| memory schema | the PostgreSQL schema `memory`, migrated by the service at start under a migrating role of its own | `application.properties` (`quarkus.flyway.*`), `backend/src/main/resources/db/migration/` |

The Dockerfile takes the tested build as a named context
(`--build-context app=backend/target/quarkus-app`), so CI and the release ship
the build the suite ran on; without that context it compiles in its own Maven
stage (`backend/Dockerfile`, stage `app`). Each release also publishes the
application as the library `ai.kumbuka:kumbuka-memory` with its declaration as
the attached artefact `json:declaration`, for builds that compose on top of the
service (`.github/workflows/release.yml`, `backend/pom.xml`, profile
`declaration`).

The service connects at run time as the role `kumbuka_memory`, which `V2`
creates where it is absent, with a placeholder password, and refuses where it
carries superuser or `BYPASSRLS` (`V2__service_role.sql`). It migrates as a
separate role that keeps ownership of everything it creates
(`V2__service_role.sql`, header; `application.properties`,
`quarkus.flyway.username`), and which `V12` refuses where it carries superuser
or `BYPASSRLS` (`V12__migrator_attribute_check.sql`).

## Components

![Components](diagrams/components.svg)

One component per package of `backend/src/main/java/ai/kumbuka/memory/`.
The arrows of the diagram are the imports between the packages at this commit.

| Package | What it holds | Depends on |
|---|---|---|
| `adapter.rest` | the REST resources under `/api`: the verbs, the declaration and whoami; the request id, the surface header, the reserved scope names and the mapping of refusals to HTTP | `adapter.payload`, `surface`, `domain`, `tenancy` |
| `adapter.mcp` | the MCP endpoint `POST /mcp`, JSON-RPC 2.0 without an MCP library, and the tool list | `adapter.payload`, `surface`, `domain` |
| `adapter.payload` | one record per answer and refusal body and per part of the JSON-RPC envelope, and the configuration of the JSON mapper | `surface`, `domain` |
| `surface` | the verb surface both adapters call; the declaration of the verbs, the address grammar, the refusal catalogue, the texts and the start-up guards | `domain`, `tenancy` |
| `domain` | the entry and digest services, the entities, the entry types, the permissions, the questions the domain asks of the platform, and the replaceable withdrawal with its community default | `repository`, `tenancy` |
| `repository` | the statements of the services against the store and the reads of the platform views | `domain`, `tenancy` |
| `platform` | the scope and tag directories that answer the domain's questions, the system roles and the facts of a call | `domain`, `repository`, `tenancy` |
| `tenancy` | the configured tenant, its binding to every transaction and migration, and the guard that refuses a start without it | nothing of this service |

No package imports `platform`: the domain declares what it needs of scopes
and tags as interfaces of its own, and `platform` implements them, as it
implements the facts of a call for the security library; the container wires
them in (the interfaces in `backend/src/main/java/ai/kumbuka/memory/domain/`
that the classes of `backend/src/main/java/ai/kumbuka/memory/platform/`
implement). The direction is acyclic except for `domain` and
`repository`, which import each other: the repository maps the entities of
the domain, and the domain services call the repositories. `tenancy` imports
no package of the service, and `surface` imports no adapter (the imports in
`backend/src/main/java/ai/kumbuka/memory/`). Outside this service, `surface`,
`domain`, `platform` and both adapters import the security library
(`ai.kumbuka.security.contract`, `ai.kumbuka.security.quarkus`).

The probe `PackageDirectionProbe` of the conformance kit
[kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards), in the version
0.1.7 that `backend/pom.xml` pins (`kumbuka-guards.version`), runs on every
build and rejects three things: a cycle between packages of any length other
than the one of `domain` with `repository`, a dependency of `tenancy` on any
package of the service, and a dependency of `surface` on an adapter (the kit's
[CATALOGUE.md](https://github.com/Kumbuka-ai/kumbuka-guards/blob/v0.1.7/CATALOGUE.md),
row `layers.PackageDirectionProbe`). It does not check that the other arrows of
the diagram exist.

## Interfaces

**The verbs.** All eight verbs are declared in `surface/AssistantVerb.java`
and `surface/SurfaceDeclaration.java`; the permission each verb method
declares is on the domain services (`domain/MemoryService.java`,
`domain/DigestService.java`, `@PermissionsAllowed`), and the names of the
permissions are in `domain/MemoryPermission.java`. The service serves the
complete, machine-readable declaration at `GET /api/declaration`
(`adapter/rest/DeclarationResource.java`, `surface/SurfaceDeclaration.java`,
`shape_version` `"3"`), with a hash over the whole as version and `ETag`; it is
the reference of every argument, answer and refusal, and this document does
not copy it. A declaration that is incomplete refuses the start
(`surface/DeclarationGuard.java`). Which role grants which permission, and how
a refused call is answered, is
[docs/roles-and-permissions.md](../roles-and-permissions.md); how the check is
built in is [docs/permission-check.md](../permission-check.md).

**REST**, under `/api` (`adapter/rest/EntryResource.java`): an address maps
onto the path `/api/{scope}/{selector}/{id}`, a listing onto `/api/{scope}` or
`/api/{scope}/{selector}`, a read by technical address onto `/api/{uuid}`, a
verb that is not plain CRUD onto a colon segment such as `:withdraw` or
`:digest` (`adapter/rest/CustomMethod.java`); the conflict token travels in
`ETag` and `If-Match`, the idempotency key of `create` in `Idempotency-Key`.
There is no `DELETE`. The route table is in the
[README](../../README.md#the-two-surfaces).

**MCP**, `POST /mcp` (`adapter/mcp/McpAdapter.java`): JSON-RPC 2.0, protocol
version `2025-06-18`, the methods `initialize`, `ping`, `tools/list` and
`tools/call`, one tool `memory_<verb>` per verb, generated from the declaration
(`adapter/mcp/McpTools.java`). The endpoint exists unless the build sets
`kumbuka.local-mcp.enabled=false` (`@IfBuildProperty` on `McpAdapter`;
`surface/LocalMcpOffIT.java`). A read by technical address is offered on REST
alone: `adapter/rest/EntryResource.java` is the one caller of
`AddressParser.technicalAddress`. The REST surface answers in the names of the MCP surface when a call
carries `Kumbuka-Surface: assistant` (`adapter/rest/SurfaceHeaderFilter.java`).

**Self-description.** Beside the declaration the service answers
`GET /api/whoami`, the subject and tenant of the presented token
(`adapter/rest/WhoamiResource.java`), and `/q/health/live` and
`/q/health/ready`, served by the SmallRye Health extension; readiness carries
the datasource's check of the runtime connection and no check of the
service's own (`application.properties`, `quarkus.smallrye-health.root-path`
and the comment above it; `backend/pom.xml`). The two literal names
`declaration` and `whoami` are refused as scope names
(`adapter/rest/ReservedScopeFilter.java`, `surface/AddressParser.java`).

**Refusals.** One envelope `{ reason, message, data }` on both surfaces, from
one catalogue (`surface/RefusalCode.java`, `surface/RefusalCatalogue.java`),
mapped to HTTP in `adapter/rest/RefusalMapper.java`; in the names of the MCP
surface it is built in one place for the MCP adapter and for REST with the
surface header (`adapter/payload/AssistantRefusals.java`) and answered as a
tool result by `adapter/mcp/McpAdapter.java`. A catalogue without a message or
remedy for a code refuses the start (`surface/RefusalCatalogueGuard.java`). An
unforeseen failure answers `UNEXPECTED_FAILURE` with a reference that stands in
the log beside it (`surface/UnexpectedFailures.java`;
`contract/PlantedFailureIT.java`).

**Request id.** `Kumbuka-Request-Id` is taken where it is a UUID and minted
otherwise, put into the logging context under `request_id` for the call, and
returned (`adapter/rest/RequestIdFilter.java`; `application.properties`,
`quarkus.log.console.format`).

**Extension points.** Two interfaces of this repository have one default
each, a plain `@ApplicationScoped` bean; a build that composes the service
replaces one with a CDI alternative, which Quarkus resolves when the
application is built ([Quarkus CDI
reference](https://quarkus.io/guides/cdi-reference); the documentation of
`domain/Withdrawal.java`). The third is an interface of the shared security
library `ai.kumbuka:kumbuka-security-contract` (`backend/pom.xml`), for which
this repository carries a `@DefaultBean`.

| Interface | What it decides | Default here |
|---|---|---|
| `domain/Withdrawal.java` | what happens to the row of an entry whose withdrawal passed every check, and whether it was destroyed or kept as a tombstone | `domain/HardDeleteWithdrawal.java`: the row is deleted |
| `tenancy/TenantResolver.java` | the tenant of the current call; never null, it refuses rather than guesses | `tenancy/ConfiguredTenantResolver.java`: the one tenant of `MEMORY_TENANT_ID` |
| `CallFactsSource` of `ai.kumbuka.security.contract` | the facts of a call the permission check decides on: subject, roles, permissions, scopes, tenant | `platform/CommunityCallFacts.java` (`@DefaultBean`): from the verified token and the platform's scope view |

Whether the address is free after a withdrawal is not concluded from the
outcome the implementation names: the service reads it back from the table
after the act (`domain/MemoryService.java`, `withdraw`). The replacement is
exercised by the tests: `surface/WithdrawalSeamIT.java` runs the service with
`surface/TombstoneWithdrawal.java`, and `tenancy/ResolverFailureIT.java` with
`tenancy/FailingTenantResolver.java`.

## Data model

The store is the schema `memory`. Its tables, columns, keys, policies and
grants are written by the migration line `V1` to `V12` in
`backend/src/main/resources/db/migration/`; Hibernate only validates the
mapping (`application.properties`,
`quarkus.hibernate-orm.database.generation=validate`). After `V12` it holds
five tables:

| Table | What it holds | Created in | Runtime role holds |
|---|---|---|---|
| `memory` | the entries, keyed by `(logical_id, version)` | `V1` | `SELECT`, `INSERT`, `UPDATE`, `DELETE` |
| `content_relation` | relations between entries (`supersedes`, `refines`, `references`); read and written by no call | `V1` | `SELECT`, `INSERT`, `UPDATE`, `DELETE` |
| `digest_preference` | the types a digest carries, per tenant and scope, with its defaults | `V4` | `SELECT` |
| `idempotency_key` | which caller spent which idempotency key on which call, and which entry the first call answered with | `V10` | `SELECT`, `INSERT`, `UPDATE` |
| `entry_tag` | which tag of the platform's vocabulary an entry carries | `V11` | `SELECT`, `INSERT`, `DELETE` |

The privileges are the `GRANT` statements of `V2`, `V4`, `V10` and `V11`, and
are listed as the expectation of the probes in
`backend/src/test/resources/kumbuka-guards-probe.yaml` (`database.grants`).

**The migrations one by one.** `V1` creates the schema, the entry and
relation tables with their checks and indexes, and the trigger that refuses a
cycle of `supersedes` edges (`V1__init.sql`). `V2` creates and checks the
runtime role and grants it its privileges (`V2__service_role.sql`). `V3`
enables and forces row-level security on both tables (`V3__tenancy_rls.sql`).
`V4` creates `digest_preference` with one default row for the tenant bound at
migration, and checks that the row was written (`V4__digest_preference.sql`).
`V5` adds a default row under the all-zero tenant and a second policy that
lets every tenant read that one row (`V5__platform_digest_preference.sql`).
`V6` adds the generated column `selector` and two listing indexes
(`V6__listing_order_and_selector.sql`); `V7` adds the listing indexes led by
the tenant (`V7__listing_indexes_by_tenant.sql`). `V8` widens the two channel
checks to admit `rest`, under new names (`V8__source_admits_rest.sql`); `V9`
renames the indexes and checks of `V1` and `V4` after their table and kind
(`V9__names_after_table_and_kind.sql`). `V10` creates `idempotency_key`
(`V10__idempotency_keys.sql`), `V11` creates `entry_tag` with a foreign key to
the entry that deletes its rows with it (`V11__entry_tag.sql`), and `V12`
refuses a migrating role with superuser or `BYPASSRLS` and changes no object
(`V12__migrator_attribute_check.sql`). The headers of `V6` to `V12` each state
why an image before the migration runs on unchanged against it (the paragraph
headed "N-1" or "ADDITIVE AND N-1 COMPATIBLE" in each file); `V8` widens two
checks by dropping and re-adding them, and `V9` renames, which no statement
of the service reads by name (`V8__source_admits_rest.sql`,
`V9__names_after_table_and_kind.sql`, headers).

**Why the key is identity and version.** The primary key of an entry is
`(logical_id, version)` although the community edition keeps `version` at 1
and edits the row in place, so that a build that keeps earlier versions can add
rows without moving the key; `is_head` and `is_deleted` exist for that build,
and every read of the service takes only rows with `is_head` and without
`is_deleted` (`repository/MemoryRepository.java`, documentation and
`IN_FORCE`; `V11__entry_tag.sql`, header).

**Keys and races.** An address in force is unique per scope, and for a private
entry per scope and author, by two partial unique indexes (`V1__init.sql`,
`uq_memory_shared_key`, `uq_memory_private_key`); two `create` on one key at
once are settled by that index at the insert, and the loser is refused
`ADDRESS_OCCUPIED` (`repository/MemoryRepository.java`;
`domain/CreateRaceIT.java`). Two first uses of one idempotency key are
serialised by `pg_advisory_xact_lock`, because no row exists yet to lock
(`repository/IdempotencyRepository.java`).

**The conflict token** is the entry's `updated_at`, set from the injected
clock to at least one microsecond after the previous value on every write that
changes the entry, so that two writes in one microsecond or a clock set back
never repeat a token; a changed row that skipped the stamp is refused when it
is flushed (`domain/Memory.java`, `changedAt`, `refuseAnUnstampedWrite`;
`domain/ConflictTokenClockIT.java`, `domain/UnstampedWriteIT.java`).

**The digest selection.** A digest takes the first selection that exists:
the tenant's row for the scope, the tenant's default row (the all-zero scope),
the default row of the all-zero tenant (`repository/DigestPreferenceRepository.java`,
`forScope`). No verb writes the table and the runtime role may only read it,
so a selection is changed by the operator in the database
(`V4__digest_preference.sql`, header and grant).

**Tenancy in the store.** Every table carries `tenant_id`; row-level security
is enabled and forced on all five, each with a policy that compares
`tenant_id` with `current_setting('app.tenant_id', true)` and so matches no
row when nothing bound a tenant (`V3__tenancy_rls.sql`, header; the policy
beside each table in `V4`, `V10` and `V11`). The ORM filters on the tenant as
a second layer (`application.properties`,
`quarkus.hibernate-orm.multitenant=DISCRIMINATOR`;
`tenancy/HibernateTenantResolver.java`).

**Who executes statements.** `repository` holds the statements of the
services. `tenancy` executes one statement of its own in two places: it binds
the tenant with `set_config('app.tenant_id', ...)` on the transaction
(`tenancy/TenantDatabaseBinding.java`) and on the connection of each
migration (`tenancy/TenantMigrationCallback.java`); these are the two native
statements outside `repository` that the guard profile declares
(`backend/src/test/resources/kumbuka-guards.yaml`, `RawSqlArchitectureProbe`).

**Columns without effect.** `memory` carries `state`, `lock`, `valid_from`
and `valid_until` (`V1__init.sql`); they are mapped (`domain/Memory.java`),
and no other main source reads or writes them (`backend/src/main/java`,
searched for the field names). `source` and `updated_source` are written
`mcp` on every create and update, whichever surface the call came through
(`domain/MemoryService.java`, `SOURCE_SERVICE`).

## Configuration and operation

| Setting | Default | Meaning | Source |
|---|---|---|---|
| `MEMORY_TENANT_ID` | none | the tenant of the deployment; the start is refused without it, when it is empty and when it is not a UUID | `tenancy/TenancyConfigurationGuard.java` |
| `MEMORY_DB_JDBC_URL` | `jdbc:postgresql://localhost:5432/kumbuka` | the database of the service and the migrations | `application.properties` |
| `MEMORY_DB_USERNAME`, `MEMORY_DB_PASSWORD` | `kumbuka_memory`, the placeholder `V2` sets | the runtime role | `application.properties`, `V2__service_role.sql` |
| `MEMORY_MIGRATOR_USERNAME`, `MEMORY_MIGRATOR_PASSWORD` | `postgres`, `postgres` | the migrating role; `V12` refuses a superuser or a role with `BYPASSRLS` | `application.properties`, `V12__migrator_attribute_check.sql` |
| `MEMORY_OIDC_ISSUER`, `MEMORY_OIDC_CLIENT_ID`, `MEMORY_OIDC_AUDIENCE` | localhost realm, `kumbuka-memory`, `https://platform.kumbuka.ai/mcp` | the tenant realm and the audience a token must carry | `application.properties` |
| `kumbuka.local-mcp.enabled` (build property) | on | whether the build carries the MCP endpoint | `adapter/mcp/McpAdapter.java` |

**Start.** On start the service migrates its schema with the migrating role
and binds the tenant before every migration (`application.properties`,
`quarkus.flyway.migrate-at-start`, `quarkus.flyway.callbacks`;
`tenancy/TenantMigrationCallback.java`). It refuses to start without a valid
tenant (`tenancy/TenancyConfigurationGuard.java`), when the principal would
not be the token's subject or no audience is checked
(`surface/IdentityConfigurationGuard.java`), and on an incomplete declaration
or refusal catalogue (`surface/DeclarationGuard.java`,
`surface/RefusalCatalogueGuard.java`).

**Health.** `/q/health/live` answers once the process runs, `/q/health/ready`
once the service has reached its database as its own role; the port 8080
carries both surfaces and the health routes, and this repository publishes no
port at an edge (`application.properties`, section "Health";
`backend/Dockerfile`, `EXPOSE 8080`).

**Logs.** Every line has the form
`HH:mm:ss LEVEL [category] (thread) [request id] message`
(`application.properties`, `quarkus.log.console.format`). The packages that
serve a caller log through one class whose methods take no text a caller
chose (`surface/PlatformLog.java`), and tenancy through its own
(`tenancy/TenancyLog.java`).

**Release.** A tag `vX.Y.Z` runs the suite at the tag and publishes, from that
one build, the image under the tag, the bare version and `latest`, the library
with its declaration to GitHub Packages, and a GitHub release with the tag's
section of [CHANGELOG.md](../../CHANGELOG.md); a tag without that section is
refused before anything is built (`.github/workflows/release.yml`).

## Quality and tests

| Level | What it proves | Where |
|---|---|---|
| Unit tests (Surefire, 15 classes `*Test`) | logic, forms, the declaration and the refusal catalogue, without a database | `backend/src/test/java/ai/kumbuka/memory/` |
| Integration tests (Failsafe, 54 classes `*IT`) | calls and stores against a real PostgreSQL 16 started through Testcontainers, with identities supplied by `@TestSecurity` | `backend/src/test/java/ai/kumbuka/memory/` (`tenancy/SubstrateDatabaseResource.java`, `realm/TestSubjectToken.java`, `backend/src/test/resources/application.properties`) |
| Conformance kit | the static, declaration and packaged-program probes of `ai.kumbuka:kumbuka-guards-service` 0.1.7, and its black-box probes, which start the image beside a PostgreSQL 16 and a Keycloak with the kit's realms; the departures of this service are declared in the guard profile, each with its reason | `backend/pom.xml` (executions `kumbuka-guards*`), `backend/src/test/resources/kumbuka-guards.yaml`, `backend/src/test/resources/kumbuka-guards-probe.yaml` |
| Compiler | NullAway as an error on every main source | `backend/pom.xml` (`maven-compiler-plugin`) |

Quarkus Dev Services are switched off, because a development datasource
connects as a superuser and every isolation assertion would then pass against
a schema without its policies (`backend/src/test/resources/application.properties`,
`quarkus.devservices.enabled=false`).

What is proven against a real database, by the tests named:

- the ORM filter keeps another tenant's rows unread with row-level security
  switched off (`tenancy/OrmTenantFilterIT.java`); the policy on every
  tenant-bound table and its refusal on a session without a binding are
  measured by the kit's `RowLevelSecurityProbe` and `FailClosedProbe`
  (named in that test's documentation);
- the roles of the provider and of the other services hold neither `USAGE`
  nor `CREATE` on the schema (`boundary/OperatorWallProbeIT.java`); the table
  privileges of the runtime role, that it owns nothing and that it holds
  nothing outside its schema but the two platform views are measured by the
  kit's `ServiceRolePrivilegeProbe`, `ServiceRoleConformanceProbe` and
  `MigratorAttributeProbe` against `database.grants` in
  `kumbuka-guards-probe.yaml`;
- a cold start on an empty database yields the schema and a running service
  (`tenancy/SchemaInventoryIT.java`); an entry laid down at `V7` survives `V8`
  to `V10` and can still be read, changed and withdrawn
  (`tenancy/MigrationSurvivalIT.java`); the default row of `V5` is readable
  by every tenant and writable by none (`tenancy/PlatformDefaultRowIT.java`);
- each check constraint refuses what it exists for
  (`tenancy/CheckConstraintProbeIT.java`), and the trigger refuses a cycle of
  `supersedes` (`tenancy/AcyclicityProbeIT.java`);
- another author's private entry, an absent address and a scope without a
  grant answer the same bytes, on both address forms
  (`surface/PrivateAndTechnicalAddressIT.java`); every call is checked against
  its permission and the caller's scopes on both surfaces
  (`surface/PermissionCheckIT.java`);
- two writers with one conflict token, two `create` on one key and two
  `create` under one idempotency key are decided one after the other
  (`domain/ConcurrentWriteIT.java`, `domain/CreateRaceIT.java`,
  `domain/IdempotencyRaceIT.java`);
- the listings are served by their indexes without a sort
  (`repository/PageListingPlanIT.java`, `tenancy/ListingIndexIT.java`).

CI runs `mvn verify`, the image build from the tested build, a start-file
check, the image scan and the code-quality analysis on every pull request
against `main` and on every push to it (`.github/workflows/ci.yml`), the
shared security gates of the organisation (`.github/workflows/security.yml`),
the check of the documentation fragment the release publishes
(`.github/workflows/docs-fragment-check.yml`) and the check of the trailers of
a pull request description (`.github/workflows/pr-trailers.yml`). The probes
of the kit and what each holds are listed in the kit's
[CATALOGUE.md](https://github.com/Kumbuka-ai/kumbuka-guards/blob/v0.1.7/CATALOGUE.md).

## Open points and risks

- **Permissions from realm roles.** The community edition maps fixed realm
  roles to permissions, tenant-wide, with no role per scope
  (`platform/SystemRoles.java`,
  [docs/roles-and-permissions.md](../roles-and-permissions.md), section 6).
  How a build with roles per scope supplies them is not answered in this
  repository beyond the replaceable facts of a call.
- **One tenant per deployment.** The tenant comes from configuration, not
  from the token (`tenancy/ConfiguredTenantResolver.java`). How a deployment
  serving several tenants resolves them is not answered in this repository.
- **The placeholder password.** `V2` creates `kumbuka_memory` with a fixed
  placeholder password that is published in this repository
  (`V2__service_role.sql`); a deployment has to replace it. Nothing in the
  service checks that it was replaced.
- **The default migrating role.** The default of `MEMORY_MIGRATOR_USERNAME` is
  `postgres` (`application.properties`), which in a stock PostgreSQL is a
  superuser, and `V12` refuses a superuser
  (`V12__migrator_attribute_check.sql`). Does a deployment that keeps the
  default fail its first migration, and should the default change?
- **The channel of a write.** `V8` admits `rest` in `source` and
  `updated_source`, and its header says the derivation that writes it comes
  with a later release; the service writes `mcp` on every surface
  (`V8__source_admits_rest.sql`; `domain/MemoryService.java`,
  `SOURCE_SERVICE`). When is the channel derived from the write path?
- **Columns without effect.** `state`, `lock`, `valid_from` and `valid_until`
  of `memory` bound nothing (see [Data model](#data-model)). Are they used by a
  later build, or dropped?
- **Relations without a call.** `content_relation` and its trigger stand in
  the store, and no call reads or writes them (see
  [Purpose and state](#purpose-and-state)). Which call will?
- **The old spelling of `open-question`.** The input still takes
  `open_question` and the store keeps that spelling; the guard profile
  declares the tolerance "until the next release"
  (`domain/EntryType.java`; `backend/src/test/resources/kumbuka-guards.yaml`,
  `VocabularyFormProbe`). Which release removes it?
