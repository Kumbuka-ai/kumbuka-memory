-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The second file of database.after: rows of both tenants in every
-- tenant-bound table of the schema memory, so that the database probes tell a
-- policy apart from an empty table. Tenant A's rows stand in its scope
-- seed-memory, tenant B's in other-memory; the entry decision.seed-b is the
-- object addresses.invisible names, which no member of tenant A sees.
--
-- memory.digest_preference needs one row of tenant B alone: V4 laid down the
-- selection of tenant A, the tenant the service was bound to when it
-- migrated, and V5 the platform row of the null tenant.
--
-- Written as the superuser, which no policy binds, so that a row of each
-- tenant lands in one script.

INSERT INTO memory.memory (logical_id, tenant_id, scope_id, is_private, owner_subject, type, key, content, source)
VALUES
    ('a0000000-0000-4000-8000-00000000e0a1', '{tenant.a}', 'a0000000-0000-4000-8000-0000000000a3', false,
     '{subject.writer}', 'decision', 'decision.seed-a', 'A seed entry of tenant A.', 'mcp'),
    ('a0000000-0000-4000-8000-00000000e0a2', '{tenant.a}', 'a0000000-0000-4000-8000-0000000000a3', false,
     '{subject.writer}', 'decision', 'decision.seed-a-related', 'A second seed entry of tenant A.', 'mcp'),
    ('b0000000-0000-4000-8000-00000000e0b1', '{tenant.b}', 'b0000000-0000-4000-8000-0000000000b1', false,
     '{subject.other}', 'decision', 'decision.seed-b', 'A seed entry of tenant B.', 'mcp'),
    ('b0000000-0000-4000-8000-00000000e0b2', '{tenant.b}', 'b0000000-0000-4000-8000-0000000000b1', false,
     '{subject.other}', 'decision', 'decision.seed-b-related', 'A second seed entry of tenant B.', 'mcp');

INSERT INTO memory.content_relation (tenant_id, from_logical_id, to_logical_id, kind) VALUES
    ('{tenant.a}', 'a0000000-0000-4000-8000-00000000e0a1', 'a0000000-0000-4000-8000-00000000e0a2', 'references'),
    ('{tenant.b}', 'b0000000-0000-4000-8000-00000000e0b1', 'b0000000-0000-4000-8000-00000000e0b2', 'references');

INSERT INTO memory.digest_preference (tenant_id, scope_id, types, include_global) VALUES
    ('{tenant.b}', '00000000-0000-0000-0000-000000000000',
     ARRAY['constraint','decision','convention','glossary','status']::TEXT[], false);

INSERT INTO memory.idempotency_key (tenant_id, scope_id, caller_subject, idempotency_key, call_name,
                                    argument_digest, entry_logical_id, first_seen_at)
VALUES
    ('{tenant.a}', 'a0000000-0000-4000-8000-0000000000a3', '{subject.writer}', 'seed-a', 'memory_create',
     'sha256:seed-a', 'a0000000-0000-4000-8000-00000000e0a1', now()),
    ('{tenant.b}', 'b0000000-0000-4000-8000-0000000000b1', '{subject.other}', 'seed-b', 'memory_create',
     'sha256:seed-b', 'b0000000-0000-4000-8000-00000000e0b1', now());

INSERT INTO memory.entry_tag (tenant_id, entry_logical_id, tag_id, attached_by) VALUES
    ('{tenant.a}', 'a0000000-0000-4000-8000-00000000e0a1', 'a0000000-0000-4000-8000-00000000a7a1', '{subject.writer}'),
    ('{tenant.b}', 'b0000000-0000-4000-8000-00000000e0b1', 'b0000000-0000-4000-8000-00000000b7b1', '{subject.other}');
