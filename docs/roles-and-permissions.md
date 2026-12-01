<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->

# Roles and permissions in the community edition

This document is for whoever runs the community edition. It says which role an account needs to
reach memory, what each role allows, and how a refused call is answered. How the check is built
into the service is described for developers in [permission-check.md](permission-check.md).

**Before you update:** from this version on, an account reaches memory only with one of the roles
below. An account that holds none of them -- however it reached memory before -- is answered as if
memory had no scope for it. Give your accounts their roles before the update.

## 1. How a call is decided

Every verb method of the service declares exactly one permission. The platform's permission check
decides each call before the method runs, against the facts of the call:

- the **subject**, taken from the token's `sub` claim;
- the **roles**, the realm roles of the token (`realm_access.roles`);
- the **permissions** those roles grant through the fixed mapping below;
- the **scopes** the account may address: every scope the platform's scope view shows this account
  in this tenant.

The call passes when it holds the permission its method declares and the scope it names is one it
may address. Only the grammar of an address is checked earlier, because it discloses nothing. The
permission is checked before the object rules -- a locked scope, a private entry, a conflict
token -- which the service decides afterwards. The service itself checks no role and no write
right of its own: the roles count only through the permissions they grant.

## 2. The permissions of the service

| Permission | Verbs |
|---|---|
| `memory.entry.read` | `read`, `query`, `digest` |
| `memory.entry.create` | `create` |
| `memory.entry.update` | `update` |
| `memory.entry.withdraw` | `withdraw` |
| `memory.entry.tag` | `tag_attach`, `tag_detach` |

The verbs are the same on both caller surfaces: on the assistant surface they are the tools
`memory_read`, `memory_query`, and so on. Reading an entry by its technical address needs
`memory.entry.read` as well, and is then checked against the scope the entry is found in.

Listing the tags a scope declares is not a verb of this service: it is a permission of the
platform, not of memory.

## 3. The roles

| Role | Permissions | Purpose |
|---|---|---|
| `owner` | `memory.entry.read`, `memory.entry.create`, `memory.entry.update`, `memory.entry.withdraw`, `memory.entry.tag` | Owns the tenant. |
| `memory-reader` | `memory.entry.read` | Reads the entries. |
| `memory-author` | `memory.entry.create`, `memory.entry.update`, `memory.entry.tag` | Writes entries; never deletes one. |
| `memory-curator` | `memory.entry.withdraw` | Withdraws entries; a withdrawal deletes the entry and frees its address. |

An account's permissions are the union of what its roles grant. `memory-curator` on its own does
not read: to curate, give `memory-reader` as well, as a rule.

Every other role grants nothing in memory -- explicitly also `administration`, `admin`, `member`
and the roles of the other services. A token that carries only such roles reaches no permission of
this service.

## 4. Granting the roles

The roles are realm roles of the identity provider: in Keycloak, roles of the tenant's realm.
They reach the service through the token's `realm_access.roles` claim, and nothing else is read. An
account without one of the roles above does not reach memory.

The roles have to arrive in the token of the client an assistant connects with, not only on the
account. Check the scope mapping of that client: a client that does not map the realm roles into
its tokens delivers a token without them, and the account behind it is refused although it holds
the roles.

## 5. Refusals

A refusal of the permission check is answered with one of the service's own codes, in the same
envelope as every other refusal. The status is the HTTP status on the generic surface (REST); on
the assistant surface (MCP) the same code arrives in a refused tool result.

| Code | Status | Meaning |
|---|---|---|
| `NOT_FOUND` | 404 | The scope is not one the account may address; or the account holds no permission of this service; or it may address no scope at all; or no facts could be established for the call. The answer is byte for byte the one for a scope that does not exist, so that a refusal never confirms that a scope exists. |
| `SCOPE_READ_ONLY` | 403 | The one permission the account holds here is `memory.entry.read`, and the call needs another. |
| `ROLE_INSUFFICIENT` | 403 | Every other case: the account holds some permission of this service, but not the one the call needs. |
| `SCOPE_LOCKED` | 409 | A write into a locked scope. Decided after the permission: only a caller that holds the permission is told the scope is locked, and the same caller gets through once the lock is lifted. |

A call without a valid token -- none, an expired one, one of another issuer or for another
audience -- is refused with 401 before any of this. A token that is valid but names no subject
yields no facts, and is answered `NOT_FOUND` as above.

The service logs a refusal by its code, never by who was refused.

## 6. Known limits of the community edition

These are limits of the community edition, by design:

- **No roles per scope.** A role applies tenant-wide, in every shared scope the account sees.
  An account that may write in one shared scope may write in every shared scope it sees.
- **No roles of the tenant's own, no groups.** Only the fixed system roles above exist; the
  mapping is code, not configuration.
- **The private scope stands outside the role model.** No role, `owner` included, makes the entries
  of another account's private scope visible: a private entry belongs to its author, and is
  answered as not found to anybody else. In its own private scope an account acts with the same
  permissions as anywhere else.
- **No filter per tool or agent.** A token carries all the roles of its account that its client
  maps, so an assistant connected through that client can do everything the account can.

The enterprise edition carries roles per scope through groups.
