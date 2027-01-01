<!--
Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/Kumbuka-ai/kumbuka-designsystem/main/assets/brand/kumbuka-logo-white.svg">
    <img src="https://raw.githubusercontent.com/Kumbuka-ai/kumbuka-designsystem/main/assets/brand/kumbuka-logo-navy.svg" alt="kumbuka.ai" width="200">
  </picture>
</p>

<h1 align="center">kumbuka-memory</h1>

<p align="center">
  <b>Governed, auditable team memory you host yourself.</b><br>
  The memory service of Kumbuka: curated constraints, decisions and conventions, served to people over REST and to assistants over MCP.
</p>

<p align="center">
  <a href="https://github.com/Kumbuka-ai/kumbuka-memory/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/Kumbuka-ai/kumbuka-memory/ci.yml?branch=main&style=flat-square&label=CI&color=FF5B1F" alt="CI"></a>
  <a href="https://github.com/Kumbuka-ai/kumbuka-memory/releases"><img src="https://img.shields.io/github/v/release/Kumbuka-ai/kumbuka-memory?style=flat-square&color=15233F&label=release" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-FF5B1F?style=flat-square" alt="License: AGPL-3.0-only"></a>
  <a href="backend/pom.xml"><img src="https://img.shields.io/badge/Java-21-15233F?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21"></a>
  <a href="backend/pom.xml"><img src="https://img.shields.io/badge/Quarkus-3.33-15233F?style=flat-square&logo=quarkus&logoColor=white" alt="Quarkus 3.33"></a>
  <a href="https://sonarcloud.io/summary/new_code?id=Kumbuka-ai_kumbuka-memory"><img src="https://sonarcloud.io/api/project_badges/measure?project=Kumbuka-ai_kumbuka-memory&metric=alert_status" alt="Quality gate"></a>
  <a href="#tenant-isolation"><img src="https://img.shields.io/badge/tenant%20isolation-row--level%20security-15233F?style=flat-square&labelColor=FF5B1F" alt="Tenant isolation: row-level security"></a>
  <a href="#private-entries"><img src="https://img.shields.io/badge/private%20entries-author%20only-15233F?style=flat-square&labelColor=FF5B1F" alt="Private entries: author only"></a>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#configuration">Configuration</a> ·
  <a href="#development">Development</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#license">License</a>
</p>

---

## What it is

A team that works with assistants keeps re-explaining the same things: the
constraints that hold, the decisions already taken, the conventions the code
follows. Kept in chat history or scattered files, that knowledge has no owner,
no audit trail and no clear boundary of who may read it.

`kumbuka-memory` is the service that holds it as **curated entries**. Every
entry has a stable address `memory://<scope>/<selector>/<id>`, a type, an
author derived from the caller's token, and content of up to 1500 characters.
An entry has no intermediate state: it is in force from the call that creates
it until the call that withdraws it.

The same eight verbs are reachable on two surfaces: a REST surface under
`/api` for a router or any HTTP client, and an MCP surface at `/mcp` so an
assistant can use the memory directly. Both validate the same bearer token
and run the same code path behind it.

It runs on your own infrastructure, against your own PostgreSQL and your own
OpenID Connect issuer. Nothing in the image names a host or carries a
credential.

## Highlights

| | |
|---|---|
| **Six entry types** | `constraint`, `decision`, `convention`, `glossary`, `status`, `open-question`. |
| **Eight verbs, two surfaces** | `create`, `read`, `update`, `withdraw`, `query`, `digest`, `tag_attach`, `tag_detach`, over REST (`/api`) and MCP (`/mcp`). |
| **Tenant isolation in the database** | PostgreSQL row-level security on every table, enforced against a runtime role that owns nothing and has no `BYPASSRLS`. |
| **Private entries stay private** | In a private scope an entry is visible to its author alone; to anyone else it is indistinguishable from an address that is unused. |
| **Server-derived authorship** | The author is the token's `sub` claim. No argument of any verb names an author. |
| **One declaration** | Tools, input schemas, answer shapes and refusal reasons come from one versioned declaration at `GET /api/declaration`. |
| **Optimistic concurrency** | Every read hands out a conflict token; `update` and `withdraw` require the latest one. |
| **Fail-closed start** | No tenant, no audience, the wrong principal claim or an incomplete refusal catalogue: the service refuses to start. |

## How it works

```mermaid
flowchart LR
    A["Assistant (MCP client)"] -->|"POST /mcp · JSON-RPC 2.0"| M[MCP adapter]
    R["Router or HTTP client"] -->|"/api/..."| E[REST adapter]
    M --> T{"Bearer token · issuer + audience"}
    E --> T
    T --> V["Verb surface · one declaration"]
    V --> S["Domain services · permission check"]
    S --> DB[("PostgreSQL · schema memory · row-level security")]
    S -.->|reads| P[("platform.scope_access · platform.tag_access")]
```

### Entries, scopes and tags

An entry lives in a **scope**. Which scopes exist, and which of them a caller
may address, is read from the platform's scope directory
(`platform.scope_access`), which this service reads and never writes. A scope
is a project scope, the tenant-wide global scope, or a private scope.

<a id="private-entries"></a>
**Private entries.** Inside a private scope, every read statement carries the
predicate "not private, or written by the caller", so an entry is visible to
its author alone. Two authors may hold the same private key side by side.
Another author's private entry is refused exactly as an unused address is,
on both address forms (`PrivateAndTechnicalAddressIT`, `AssistantRefusalIT`).

**Tags.** An entry carries tags from the vocabulary its scope declares on the
platform, read through `platform.tag_access`; this service declares none.
`read` answers them under `fields.tags`, `query` narrows by one with `tag`,
and `digest` with `tags` returns every constraint and, of the other types,
only the entries that carry one of the tags. Attaching or detaching a tag
moves neither the conflict token nor the change time of the entry.

**Withdrawal.** `withdraw` takes an entry out of force. In this service a
withdrawal deletes the entry and frees its address, and the answer says so.

<a id="tenant-isolation"></a>
### Tenant isolation

Each deployment serves one tenant, named by `MEMORY_TENANT_ID`. Isolation is
enforced twice: Hibernate filters every ORM statement on the tenant column,
and PostgreSQL row-level security policies (`V3__tenancy_rls.sql`) bind the
runtime role. That role owns nothing, holds only the privileges `V2` grants
explicitly, and carries neither superuser nor `BYPASSRLS`, so the policies
apply to it. Migrations run under a separate role that keeps ownership. The
probes under `backend/src/test/java/ai/kumbuka/memory/tenancy/` and
`.../boundary/` run against a real PostgreSQL to show both hold.

### The two surfaces

<details>
<summary><b>REST surface</b> (<code>/api</code>)</summary>

An address maps onto the path, the compound verbs use colon notation, and the
conflict token travels as `ETag` / `If-Match`. `create` accepts an
`Idempotency-Key` header.

| Method | Path | Verb |
|---|---|---|
| `GET` | `/api/{scope}` | `query` over every selector |
| `GET` | `/api/{uuid}` | `read` by technical address |
| `POST` | `/api/{scope}:digest` | `digest` |
| `GET` | `/api/{scope}/{selector}` | `query` inside one selector |
| `POST` | `/api/{scope}/{selector}` | `create` |
| `GET` | `/api/{scope}/{selector}/{id}` | `read` |
| `PATCH` | `/api/{scope}/{selector}/{id}` | `update` |
| `POST` | `/api/{scope}/{selector}/{id}:withdraw` | `withdraw` |
| `POST` | `/api/{scope}/{selector}/{id}:tag_attach` | `tag_attach` |
| `POST` | `/api/{scope}/{selector}/{id}:tag_detach` | `tag_detach` |
| `GET` | `/api/declaration` | the declaration (see below) |
| `GET` | `/api/whoami` | the caller's subject and bound tenant |

There is no `DELETE`; a verb addressed at the wrong depth answers `405`.

</details>

<details>
<summary><b>MCP surface</b> (<code>/mcp</code>)</summary>

JSON-RPC 2.0 over HTTP `POST`, protocol version `2025-06-18`, with the methods
`initialize`, `tools/list`, `tools/call` and `ping`. Eight tools:

`memory_create`, `memory_read`, `memory_update`, `memory_withdraw`,
`memory_query`, `memory_digest`, `memory_tag_attach`, `memory_tag_detach`.

`memory_query` pages with `page_size` (default 50, at most 200) and an
`after` cursor. The surface offers no discovery of an authorization server, so
a client is configured with a bearer token rather than connected by address
alone. Reading by technical address is offered on the REST surface only.

</details>

<details>
<summary><b>The declaration and the refusal contract</b></summary>

The tool list, input schemas, descriptions, suggested next steps and the
catalogue of refusal reasons all come from one declaration, served at
`GET /api/declaration` with its version (a hash over the whole) as the `ETag`.
Each release publishes it beside the jar as
`ai.kumbuka:kumbuka-memory:<version>:json:declaration`.

- Every input schema is closed at every level: an undeclared argument is
  refused with the names that are declared, never silently dropped.
- Every refusal is `{ reason, message, data }` on both surfaces, and its
  message is built from the reason's texts alone. No value the caller sent,
  no content of an entry and no internal error text reaches the caller.
- All caller-facing texts live in the message bundles under
  `backend/src/main/resources/messages/`.
- A request that is not a tool call (not JSON, unknown method or tool,
  `arguments` not an object) is answered as a JSON-RPC protocol error.
- An unforeseen failure answers `UNEXPECTED_FAILURE` with a report reference
  that stands in the log beside it. That log line, at ERROR, carries the
  reference and the class names of the failure's chain of causes, never their
  messages and no stack frames.
- The service does not start when it could raise a reason the catalogue does
  not declare, or when a reason lacks its texts.

</details>

### Permissions

Every verb method requires one permission (`memory.entry.read`, `.create`,
`.update`, `.withdraw`, `.tag`), granted by realm roles in the token
(`owner`, `memory-reader`, `memory-author`, `memory-curator`). The mapping and
how refusals are answered are in
[docs/roles-and-permissions.md](docs/roles-and-permissions.md); how the check
is built in is in [docs/permission-check.md](docs/permission-check.md).

## Quick start

The service is published as a container image on GHCR. It needs:

- a **PostgreSQL** database that already carries the platform's `platform`
  schema (scope and tag directory), as migrated by
  [kumbuka-server](https://github.com/Kumbuka-ai/kumbuka-server);
- an **OpenID Connect issuer** whose tokens carry the configured audience and
  the realm roles above;
- a **migrator role** with `CREATEROLE` and `CREATE` on the database. On first
  start Flyway creates the `memory` schema and the runtime role
  `kumbuka_memory`.

```bash
docker run --rm -p 8080:8080 \
  -e MEMORY_TENANT_ID=<tenant-uuid> \
  -e MEMORY_DB_JDBC_URL=jdbc:postgresql://<db-host>:5432/kumbuka \
  -e MEMORY_DB_PASSWORD=<runtime-role-password> \
  -e MEMORY_MIGRATOR_USERNAME=<migrator-role> \
  -e MEMORY_MIGRATOR_PASSWORD=<migrator-password> \
  -e MEMORY_OIDC_ISSUER=https://<issuer>/realms/<realm> \
  -e MEMORY_OIDC_AUDIENCE=<audience> \
  ghcr.io/kumbuka-ai/kumbuka-memory:latest
```

> [!IMPORTANT]
> The migration creates `kumbuka_memory` with a placeholder password that is
> published in this repository. Rotate it (`ALTER ROLE kumbuka_memory PASSWORD …`)
> **before the service first connects**, and pass the new value as
> `MEMORY_DB_PASSWORD`.

Then check readiness, which reports `UP` only once the service has reached the
database as its own unprivileged role:

```bash
curl -s http://localhost:8080/q/health/ready
```

Images are tagged `vX.Y.Z`, `X.Y.Z` and `latest`.

## Configuration

Everything that names an environment is an environment variable with the
`MEMORY_` prefix. Defaults point at `localhost` for development; there is no
deployment hostname in this repository.

| Variable | Default | Meaning |
|---|---|---|
| `MEMORY_TENANT_ID` | none, **required** | The tenant this deployment serves. Unset, empty or not a UUID, the service refuses to start. |
| `MEMORY_DB_JDBC_URL` | `jdbc:postgresql://localhost:5432/kumbuka` | The database, used by both connections. |
| `MEMORY_DB_USERNAME` | `kumbuka_memory` | The **runtime** role: owns nothing, no superuser, no `BYPASSRLS`. |
| `MEMORY_DB_PASSWORD` | `change-me-kumbuka-memory` | The runtime role's password. Rotate before first connect. |
| `MEMORY_MIGRATOR_USERNAME` | `postgres` | The **migrating** role (`CREATEROLE`, `CREATE`); owns what it creates. Never the role the service runs as. |
| `MEMORY_MIGRATOR_PASSWORD` | `postgres` | The migrating role's password. |
| `MEMORY_OIDC_ISSUER` | `http://localhost:8180/realms/kumbuka` | The issuer whose tokens are accepted. |
| `MEMORY_OIDC_CLIENT_ID` | `kumbuka-memory` | This service's client in that realm. |
| `MEMORY_OIDC_AUDIENCE` | `https://platform.kumbuka.ai/mcp` | The audience a token must carry. Set it to your platform's identifier. |

The HTTP port is `8080`. It carries both caller surfaces and the health routes
`/q/health/live` and `/q/health/ready`. This repository publishes no port at
an edge; whether one reaches the service is the deploying stack's decision.

## Development

Requirements: JDK 21, Maven 3.9, and Docker.

```bash
cd backend
mvn verify
```

Two dependencies (the permission check `kumbuka-security-*` and the
conformance kit `kumbuka-guards-service`) are resolved from GitHub Packages.
GitHub Packages requires authentication even for public packages, so add a
server `github` with a token that has `read:packages` to your
`~/.m2/settings.xml`.

The suite runs in full on every `mvn verify`, with **no opt-in profile**:

| Layer | Runs as | What it covers |
|---|---|---|
| Unit tests | Surefire, `*Test` | Logic without a database. |
| Integration tests | Failsafe, `*IT` | Every database path against a real PostgreSQL 16 started by Testcontainers: row-level security, migrations, isolation, concurrency, both surfaces. The identity of a test is supplied by `@TestSecurity`, without a realm. |
| Conformance probes | Surefire executions `kumbuka-guards*`, Failsafe execution `kumbuka-guards-probes` | The static, declaration and packaged-program probes of [kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards), against `src/test/resources/kumbuka-guards.yaml`; and its black-box probes, which start the image beside a PostgreSQL 16 and a Keycloak with the kit's realms, against `src/test/resources/kumbuka-guards-probe.yaml`: among them the privileges of the runtime role and the health and whoami routes. |

Quarkus DevServices are disabled on purpose: a development datasource connects
as a superuser, a superuser bypasses row-level security, and every isolation
assertion would then pass against a schema without its policies.

<details>
<summary><b>CI and releases</b></summary>

- **`ci.yml`** runs on pushes and pull requests to `main`: `mvn verify`, a
  Docker build from the tested build output, a start-file check and a Trivy
  image scan, then the SonarQube Cloud analysis with JaCoCo coverage.
- **`security.yml`** runs the shared security gates.
- **`release.yml`** runs on a `vX.Y.Z` tag. The version comes from the tag and
  from no file. It refuses a version already on GHCR, re-runs the full suite at
  the tag, builds and scans the image, pushes
  `ghcr.io/kumbuka-ai/kumbuka-memory:{vX.Y.Z, X.Y.Z, latest}`, deploys the
  library `ai.kumbuka:kumbuka-memory:X.Y.Z` and its declaration to GitHub
  Packages, and only then creates the GitHub release, whose text is the tag's
  section of [`CHANGELOG.md`](CHANGELOG.md). A tag without that section is
  refused before anything is built.
- **`docs-fragment-check.yml`** checks the documentation fragment the release
  publishes.
- **`pr-trailers.yml`** checks the trailers at the end of a pull request
  description.

</details>

## Project layout

```text
backend/
├── Dockerfile                       multi-stage image build (JRE 21, port 8080)
├── pom.xml
└── src/main/
    ├── java/ai/kumbuka/memory/
    │   ├── adapter/                 REST (rest/), MCP (mcp/) and their payloads
    │   ├── surface/                 verbs, declaration, refusal catalogue, start guards
    │   ├── domain/                  entries, types, permissions, services
    │   ├── repository/              persistence
    │   ├── platform/                reads of the platform's scope and tag directory
    │   └── tenancy/                 tenant resolution and binding
    └── resources/
        ├── application.properties
        ├── db/migration/            Flyway migrations
        └── messages/                every caller-facing text
docs/
├── architecture/                    architecture documentation, its model (workspace.dsl) and diagrams
├── roles-and-permissions.md         roles, permissions and refusals, for whoever runs the service
└── permission-check.md              how the permission check is built in, for developers
.github/workflows/                   ci, release, security, docs-fragment-check, pr-trailers
```

## Architecture

One Quarkus service with two thin adapters, REST and MCP, over one verb
surface, domain services and a repository layer, on its own PostgreSQL schema
isolated per tenant by row-level security, reading scopes and tags from views
the platform publishes. The architecture documentation is in
[docs/architecture](docs/architecture/README.md).

## Part of Kumbuka

| Repository | What it is |
|---|---|
| [kumbuka](https://github.com/Kumbuka-ai/kumbuka) | Start here: what Kumbuka is, its concepts and documentation |
| [kumbuka-server](https://github.com/Kumbuka-ai/kumbuka-server) | The core management service: scopes, members, settings and the tenancy directory |
| [kumbuka-memory](https://github.com/Kumbuka-ai/kumbuka-memory) | Memory service: curated rules, decisions and conventions **(this repository)** |
| [kumbuka-dispatch](https://github.com/Kumbuka-ai/kumbuka-dispatch) | Dispatch service: commissioned work and its returns |
| [kumbuka-worklist](https://github.com/Kumbuka-ai/kumbuka-worklist) | Worklist service: the inventory of what is to be done |
| [kumbuka-documents](https://github.com/Kumbuka-ai/kumbuka-documents) | Documents service: documents filed in the folders of a scope |
| [kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards) | Conformance kit: one set of guards run against every service |
| [kumbuka-designsystem](https://github.com/Kumbuka-ai/kumbuka-designsystem) | Design tokens, components and rules for the Kumbuka interfaces |
| [cimd-proxy](https://github.com/Kumbuka-ai/cimd-proxy) | OAuth 2.1 server that lets MCP clients connect by URL alone |
| [workflows](https://github.com/Kumbuka-ai/workflows) | Shared CI security gates as reusable GitHub workflows |

## License

Licensed under the [GNU Affero General Public License v3.0 only](LICENSE)
(`AGPL-3.0-only`).

© 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
