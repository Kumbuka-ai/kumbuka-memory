<!--
Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# Changelog

Changes a caller or an operator of the memory service notices, newest first.
Each names what changed on the wire or in operation and what to do about it.
One section `## X.Y.Z` per version; what is merged and not yet released stands
under `## Unreleased`.

Before the tag, the pull request that prepares the release drafts the section
with `scripts/changelog/generate.sh --kind public` of Kumbuka-ai/workflows from
the titles of the merged pull requests and rewrites the draft for its readers.
The release workflow refuses a tag without its section, and the section becomes
the text of the GitHub release.

## Unreleased

### On the wire

- **A technical failure of the tenant resolver answers `UNEXPECTED_FAILURE`.**
  The request filter no longer lets it out before the adapters as a bare 500:
  REST answers 500 `UNEXPECTED_FAILURE` with a fresh reference under
  `data.reference` and the call under `data.attempted`, MCP a tool error of
  that code instead of a failure of the transport; a refusal of the resolver
  is still answered at the HTTP boundary. Comes with the conformance kit
  `kumbuka-guards` 0.1.7 and its copy of `TenantRequestFilter`.
- **A call whose permission facts cannot be read answers
  `UNEXPECTED_FAILURE`.** Where the scope directory behind the permission
  check fails for an authenticated call (the database stopped, a grant of the
  runtime role revoked), REST answers 500 `UNEXPECTED_FAILURE` with a fresh
  reference under `data.reference`, and MCP a tool error of that code with its
  own reference; each reference stands in one line of the log at `ERROR`, with
  the class names of the failure and without its message. It answered 401 with
  a `WWW-Authenticate: Bearer` challenge, as if the token had been refused, so
  a client signed in again where it should report the reference. Comes with
  the permission check `kumbuka-security-quarkus` 0.14.1.
- **Every REST call refuses what it does not declare.** A query parameter on
  `create`, `update`, `withdraw`, `tag_attach`, `tag_detach` and `digest`, and
  a member of the body of `create`, `withdraw` and `digest` that the call does
  not declare (at the top level, or inside `fields` of `create`), answer
  `ARGUMENT_UNKNOWN` 400 with `data.accepts`, before the scope is looked at;
  they were read past and dropped. The body of `withdraw` declares no member
  (the address is the path, the conflict token `If-Match`), so any member in
  it is refused with an empty `data.accepts`, and a body that is no JSON object
  is refused as on `create`; a withdrawal without a body or with `{}` is
  unchanged. `read` and `update` refused them already.
- **`next` on REST names the REST verb alone.** Without
  `Kumbuka-Surface: assistant`, `next[].call` of an answer about an entry and
  of a withdrawal is `read`, `update`, `withdraw` or `create`, the call's name
  on REST (C6.2), where it was the name followed by the entry's complete
  address. The address the call acts on is the one the answer names under
  `address`.
- **An idempotency key outside 1 to 255 printable ASCII characters is
  refused.** `create` with such a key in `Idempotency-Key`, and `memory_create`
  with such an `idempotency_key`, answer `ARGUMENT_INVALID` 400 naming
  `idempotency_key`, before the scope is looked at; such a key was accepted.
  A key sent empty (an `Idempotency-Key` header with no value, or
  `idempotency_key: ""`) is such a key and is refused, where it was taken as no
  key. No key is only the header left out, or the argument left out or `null`.
  A key of spaces in `idempotency_key` is a key: held as sent, not trimmed,
  where it was taken as no key. A header value carries no surrounding
  whitespace (RFC 9110), so an `Idempotency-Key` header of spaces arrives
  empty and is refused.
- **An unreadable cursor is refused before the scope.** `query` and
  `memory_query` with an `after` that is no cursor answer `CURSOR_MALFORMED`
  400 on a scope the caller cannot see as on one it can, where they answered
  `NOT_FOUND` on the former. The form of a cursor says nothing about a scope;
  its binding to the scope is still decided after it (`CURSOR_FOREIGN`).
- **A page is exactly `{objects, next_cursor}`.** The answer of `query` on
  REST and of `memory_query` no longer carries `unaddressable`; the declared
  answer shape `ENTRY_LISTING` names the two members alone, and the version of
  the declaration changes with it. The count of entries no page can address
  stays in the answer of `digest`.
- **`SCOPE_READ_ONLY` carries `data.attempted` alone.** On MCP and on REST
  under `Kumbuka-Surface: assistant`, the refusal of a write to a caller whose
  permissions are read permissions only no longer carries `data.state` and
  `data.next`; its row of the shared code table names no further member. The
  message still names the reads the caller may make.

### Operation

- **Quarkus is raised from 3.33.4 to the patch version 3.33.5.1.** The
  platform BOM now brings brotli4j 1.24.0 and parsson 1.1.9, which removes a
  critical vulnerability in brotli4j (GHSA-x524-jrqf-vwq6) and a high one in
  parsson (CVE-2026-9563) from the image.
- **The library release no longer runs the board entry.** The deploy with
  `-Pdeclaration` skips the execution `kumbuka-guards-board`: it runs no tests,
  so the board read only reports from before the build and refused the deploy
  of the library after a green suite. The board of the suite, `mvn verify`,
  still runs with `--check`.
- **The migration line refuses a migrator exempt from row-level security.**
  `V12__migrator_attribute_check.sql` raises where the role Flyway connects as
  (`MEMORY_MIGRATOR_USERNAME`) is a superuser or carries `BYPASSRLS`, as `V2`
  already did for the runtime role. A deployment that migrates the schema as a
  superuser stops at its first start with this release, naming the role;
  migrate as a role created with `CREATEROLE` and without `SUPERUSER` and
  `BYPASSRLS`, holding `CREATE` on the database.
