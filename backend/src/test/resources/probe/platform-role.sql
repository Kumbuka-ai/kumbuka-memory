-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The first file of database.before (kumbuka-guards-probe.yaml): the
-- platform's runtime role, before the platform chain runs.
--
-- The chain does not create it: its name differs by installation, and V24 of
-- the chain reads it out of the catalogue rather than naming it. A deployment
-- has a role the operator provisioned; platform-owners.sql hands it the
-- platform's tables and views after the chain. NOSUPERUSER and NOBYPASSRLS,
-- because an owner carrying either makes FORCE ROW LEVEL SECURITY inert on
-- everything it owns. Idempotent: the probes share one cluster, roles are
-- cluster-wide, and every database of a run lays this file down again.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'kumbuka') THEN
        CREATE ROLE kumbuka NOLOGIN NOSUPERUSER NOBYPASSRLS;
    END IF;
END
$$;
