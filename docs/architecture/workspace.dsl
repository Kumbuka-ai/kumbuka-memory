# Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
# SPDX-License-Identifier: AGPL-3.0-only
# This file is part of Kumbuka and is licensed under the GNU Affero
# General Public License v3.0 only. See the LICENSE file in the
# repository root for the full licence text.
#
# The model of kumbuka-memory and its views: the single source of every
# diagram under diagrams/. Neighbours are external elements with the name they
# use for themselves. The elements are explained, with their sources in this
# repository, in README.md beside this file; the relations between the
# components are the imports between the packages.
workspace "kumbuka-memory" "Architecture of kumbuka-memory" {

    !identifiers hierarchical

    model {
        person = person "Person" "Reads and curates the entries of a scope through a console, a router or a program."
        operator = person "Operator" "Runs the installation: configures and starts the image, rotates the runtime role's password and sets the digest selection in the database."
        agent = softwareSystem "Assistant or agent" "Reads and writes entries through the tools memory_<verb>." {
            tags "External"
        }
        issuer = softwareSystem "OIDC issuer" "The tenant realm that issues the bearer tokens the service accepts." {
            tags "External"
        }
        server = softwareSystem "kumbuka-server" "The core management service: scopes, members, settings and the tenancy directory." {
            tags "External"
            views = container "platform views" "platform.scope_access and platform.tag_access, published in the database the service shares." "PostgreSQL views" {
                tags "Database" "External"
            }
        }

        memory = softwareSystem "kumbuka-memory" "Governed, auditable team memory: curated constraints, decisions and conventions, served over REST and MCP." {
            app = container "kumbuka-memory" "Serves the eight verbs on REST and MCP, checks every call and reads and writes the entries of a tenant." "Java 21, Quarkus 3.33, container image" {
                properties {
                    "modules" "memory"
                }

                rest = component "adapter.rest" "REST resources under /api: the verbs, the declaration and whoami, the request id, the surface header, the reserved scope names and the mapping of refusals to HTTP." "JAX-RS"
                mcp = component "adapter.mcp" "The MCP endpoint POST /mcp, JSON-RPC 2.0, hand-written, and the tool list." "JAX-RS"
                payload = component "adapter.payload" "Records of every answer and refusal body and of the JSON-RPC envelope." "Jackson"
                surface = component "surface" "The verb surface both adapters call: the declaration, the address grammar, the refusal catalogue, the texts and the start-up guards." "Java"
                domain = component "domain" "The entry and digest services, the entities, the types, the permissions and the withdrawal with its community default." "Java, JPA entities"
                repository = component "repository" "The statements of the services against the store and the reads of the platform views." "JPA, native SQL"
                platform = component "platform" "The scope and tag directories, the system roles and the facts of a call." "Java"
                tenancy = component "tenancy" "Binds the configured tenant to every transaction and every migration with a statement of its own (set_config), and refuses a start without one." "Hibernate, CDI, native SQL"
            }
            store = container "memory schema" "The migration line V1 to V12: five tables, row-level security forced on each." "PostgreSQL schema" {
                tags "Database" "External"
            }
        }

        person -> memory.app.rest "Reads and curates entries" "REST, JSON over HTTPS"
        agent -> memory.app.mcp "Calls the tools memory_<verb>" "MCP, JSON-RPC 2.0 over HTTPS"
        agent -> memory.app.rest "Calls the verbs, header Kumbuka-Surface: assistant" "REST, JSON over HTTPS"
        operator -> memory.store "Rotates the runtime role's password, sets the digest selection" "psql"

        memory.app.rest -> memory.app.surface "Calls"
        memory.app.rest -> memory.app.payload "Answers with"
        memory.app.mcp -> memory.app.surface "Calls"
        memory.app.mcp -> memory.app.payload "Answers with"
        memory.app.payload -> memory.app.surface "Reads the declaration and refusals from"
        memory.app.payload -> memory.app.domain "Uses the view and exception types of"
        memory.app.rest -> memory.app.domain "Uses the address, view, listing and exception types of"
        memory.app.mcp -> memory.app.domain "Uses the address, view, page and exception types of"
        memory.app.surface -> memory.app.domain "Calls the services of"
        memory.app.platform -> memory.app.domain "Answers the scope and tag questions of, refuses with the reasons of"
        memory.app.platform -> memory.app.repository "Reads the platform views through"
        memory.app.domain -> memory.app.repository "Reads and writes through"
        memory.app.repository -> memory.app.domain "Maps the entities of"
        memory.app.rest -> memory.app.tenancy "Reads the tenant from"
        memory.app.surface -> memory.app.tenancy "Is marked tenant-bound by"
        memory.app.platform -> memory.app.tenancy "Is marked tenant-bound by, reads the tenant from"
        memory.app.domain -> memory.app.tenancy "Is bound to the tenant by"
        memory.app.repository -> memory.app.tenancy "Is bound to the tenant by"

        memory.app.repository -> memory.store "Reads and writes as role kumbuka_memory" "JDBC"
        memory.app.repository -> server.views "Reads, SELECT only" "JDBC"
        memory.app.tenancy -> memory.store "Sets app.tenant_id per transaction and migration" "JDBC"
        memory.app -> issuer "Validates bearer tokens against" "OIDC over HTTPS"
    }

    views {
        systemContext memory "context" {
            include *
            autoLayout lr
        }
        container memory "container" {
            include *
            autoLayout lr
        }
        component memory.app "components" {
            include *
            autoLayout lr
        }
        # Colours and strokes come from kumbuka-c4.puml at render time. The one
        # style here is the shape of a store: without it the C4-PlantUML export
        # writes a store as a plain container, and the theme's store styles
        # (container_db, system_db) never apply.
        styles {
            element "Database" {
                shape cylinder
            }
        }
    }
}
