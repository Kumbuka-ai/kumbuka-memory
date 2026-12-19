-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- After the platform chain (database.before): the deployment's
-- owner-normalisation sweep. The chain runs as the superuser, and a table or
-- view a superuser owns is read past FORCE ROW LEVEL SECURITY, silently. A
-- deployment hands every table and view of the platform's schemas to the
-- platform's runtime role; this file does the same and nothing more.
--
-- Functions are left alone: platform.tenant_id_by_alias is owned by
-- kumbuka_alias_resolver because V24 of the chain put it there, and that
-- ownership is the mechanism. The service's own schema, memory, does not exist
-- yet when this runs; what owns its relations is the service's migrator.
DO $$
DECLARE
    r record;
BEGIN
    FOR r IN
        SELECT n.nspname, c.relname, c.relkind
          FROM pg_catalog.pg_class c
          JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
         WHERE n.nspname IN ('platform', 'public')
           AND c.relkind IN ('r', 'v')
    LOOP
        EXECUTE format('ALTER %s %I.%I OWNER TO kumbuka',
                       CASE r.relkind WHEN 'v' THEN 'VIEW' ELSE 'TABLE' END,
                       r.nspname, r.relname);
    END LOOP;
END
$$;
