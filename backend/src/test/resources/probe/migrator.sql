-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The last file of database.before: the migrator of the service's own schema,
-- as a deployment provisions it before the image starts.
--
-- CREATEROLE and nothing more: creating and configuring the runtime role is
-- the one privileged act the migration line performs, and a migrator carrying
-- SUPERUSER or BYPASSRLS would own relations no policy binds. CREATE on the
-- database lets Flyway create the schema memory, which the migrator then owns.
--
-- The ADMIN OPTION is the provisioning step the platform chain makes
-- necessary: its V22 creates kumbuka_memory by name, before this service
-- migrates, so V2 of this service finds a role it did not create and refuses
-- at its ALTER ROLE unless the migrator administers it (the remedy V2 names
-- in its own message). Idempotent, because the probes share one cluster.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'kumbuka_memory_migrator') THEN
        CREATE ROLE kumbuka_memory_migrator LOGIN CREATEROLE NOSUPERUSER NOBYPASSRLS
            PASSWORD 'kit-test-only-migrator';
    END IF;
END
$$;

GRANT CREATE ON DATABASE "{database.name}" TO kumbuka_memory_migrator;
GRANT kumbuka_memory TO kumbuka_memory_migrator WITH ADMIN OPTION;
