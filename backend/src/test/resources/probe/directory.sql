-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The first file of database.after: the platform's directory as the platform
-- keeps it for a real installation, written into the tables of the platform
-- chain once the service has migrated. The service reads it through
-- platform.scope_access and platform.tag_access and never writes it.
--
-- Two tenants, each a team with the alias the kit realm's tokens carry. In
-- tenant A: the visible scope probe-memory, the locked scope locked-memory,
-- and seed-memory, which holds the seed of the database probes; every member
-- of the kit realm kumbuka-probe is an active member, so each sees all three.
-- In tenant B: other-memory, which its one member sees and no member of A.
-- What each member may do in a scope is not written here: the service reads
-- it from the realm roles of the token (settings.Identity of the profile).
--
-- Written as the superuser, which no policy binds: the rows are the
-- platform's, and the service's roles never write them.

INSERT INTO platform.team (tenant_id, name, alias) VALUES
    ('{tenant.a}', 'Probe A', '{organization.a}'),
    ('{tenant.b}', 'Probe B', '{organization.b}');

INSERT INTO platform.scope (id, tenant_id, name, slug, kind, locked) VALUES
    ('a0000000-0000-4000-8000-0000000000a1', '{tenant.a}', 'probe-memory',  'probe-memory',  'project', false),
    ('a0000000-0000-4000-8000-0000000000a2', '{tenant.a}', 'locked-memory', 'locked-memory', 'project', true),
    ('a0000000-0000-4000-8000-0000000000a3', '{tenant.a}', 'seed-memory',   'seed-memory',   'project', false),
    ('b0000000-0000-4000-8000-0000000000b1', '{tenant.b}', 'other-memory',  'other-memory',  'project', false);

INSERT INTO platform.user_account (tenant_id, subject, email, role, status) VALUES
    ('{tenant.a}', '{subject.writer}',   'probe-writer@probe.invalid',   'member', 'active'),
    ('{tenant.a}', '{subject.second}',   'probe-second@probe.invalid',   'member', 'active'),
    ('{tenant.a}', '{subject.reader}',   'probe-reader@probe.invalid',   'member', 'active'),
    ('{tenant.a}', '{subject.roleless}', 'probe-roleless@probe.invalid', 'member', 'active'),
    ('{tenant.b}', '{subject.other}',    'probe-other@probe.invalid',    'member', 'active');

-- One tag of the vocabulary in each tenant's seed scope, which the seed's
-- entry_tag rows carry.
INSERT INTO platform.tag (id, tenant_id, scope_id, token, status, created_by) VALUES
    ('a0000000-0000-4000-8000-00000000a7a1', '{tenant.a}', 'a0000000-0000-4000-8000-0000000000a3', 'seed', 'declared', 'platform-admin'),
    ('b0000000-0000-4000-8000-00000000b7b1', '{tenant.b}', 'b0000000-0000-4000-8000-0000000000b1', 'seed', 'declared', 'platform-admin');
