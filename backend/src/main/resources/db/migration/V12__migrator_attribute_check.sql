-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- ===========================================================================
-- V12: the migrator is bound by row-level security, checked rather than
-- assumed.
--
-- N-1: no object of the schema changes. The migration reads the catalogue
-- and raises or does nothing, so an image before this one runs on unchanged
-- against a schema that carries it.
--
-- WHY
--
-- The migrator owns every table of this schema and every view it will ever
-- hold, and runs the DML of the migration line under the policies. A
-- superuser and a role carrying BYPASSRLS are exempt from every policy, FORCE
-- ROW LEVEL SECURITY included: a migration run under either writes past the
-- tenant binding without an error, and a view such a role owns reads its base
-- tables past every policy, returning rows and raising nothing. V2 checks the
-- two attributes on the runtime role kumbuka_memory; nothing in the line
-- checked them on the role that runs it.
--
-- So this migration checks current_user, the role Flyway connects as, and
-- RAISES where either attribute holds, as V2 does for the runtime role. It
-- does not repair: the migrator cannot take an attribute away from itself,
-- and a migration that quietly changed a security attribute could quietly
-- add one. The decision stays with whoever created the role, and the message
-- says what to change.
--
-- WHEN IT RUNS
--
-- Once, like every versioned migration: on a fresh database as part of the
-- line, and on an existing one at the first start of an image that carries
-- it. A deployment that migrates this schema as a superuser stops here, at
-- that start, with the message below, and starts once the migrator is a role
-- without SUPERUSER and BYPASSRLS (CREATEROLE, and CREATE on the database).
-- ===========================================================================

DO $do$
DECLARE
    is_super  boolean;
    is_bypass boolean;
BEGIN
    SELECT rolsuper, rolbypassrls INTO is_super, is_bypass
      FROM pg_catalog.pg_roles
     WHERE rolname = current_user;

    IF is_super OR is_bypass THEN
        RAISE EXCEPTION
            'the migrating role % carries superuser=% bypassrls=% — either one exempts it '
            'from every row-level-security policy of this schema, so its DML would pass '
            'the tenant binding unchecked and every relation it owns would be read past '
            'the policies. Migrate as a role created with CREATEROLE and without SUPERUSER '
            'and BYPASSRLS.', current_user, is_super::text, is_bypass::text
            USING ERRCODE = 'P0001';
    END IF;
END
$do$;
