/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.adapter.rest;

import ai.kumbuka.memory.surface.SurfaceDeclaration;
import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.Map;

/**
 * The service's declaration (C5.1, ADR-0039), at the first literal path of
 * the REST surface (C3.2), with its version as the {@code ETag}, so that a
 * reader can ask whether it changed without reading it. The one path that
 * serves it; {@code /api} itself carries no route.
 *
 * <p>Every verb with its identity, effect class, arguments, answer, refusals
 * and texts, and the version they carry together -- the statement the router
 * builds its surface from. A path below {@code /api/declaration} is refused
 * before it is matched ({@link ReservedScopeFilter}).
 *
 * <p>Authenticated as every other route of this surface, and with no role:
 * the declaration is a statement about the scheme, the same for every caller
 * who may reach the service (C5.2).
 */
@Path("/api/declaration")
@Authenticated
public class DeclarationResource {

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response declaration() {
        Map<String, Object> declaration = SurfaceDeclaration.asMap();
        return Response.ok(declaration)
            .tag(new EntityTag(String.valueOf(declaration.get("version"))))
            .build();
    }
}
