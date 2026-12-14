/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import ai.kumbuka.memory.contract.Mcp;
import ai.kumbuka.memory.platform.PlatformFixture;
import ai.kumbuka.memory.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.memory.contract.Mcp.args;
import static ai.kumbuka.memory.surface.SurfaceFixture.API;
import static ai.kumbuka.memory.surface.SurfaceFixture.call;
import static ai.kumbuka.memory.surface.SurfaceFixture.fields;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The REST surface with {@code Kumbuka-Surface: assistant}: it answers in the
 * vocabulary of the assistant surface, and that is all the header changes.
 *
 * <p>Each comparison is a JSON value against a JSON value — the body of the
 * REST answer against {@code structuredContent} of the service's own MCP
 * adapter, for the same call by the same identity at the same entry. Where a
 * write happens once, the REST answer of the write is held against the MCP
 * adapter's read of the entry it left, which answers in the same shape.
 *
 * <p>A value the header cannot take is {@code HEADER_INVALID} 400 with no
 * {@code data}, decided after the caller is authenticated and before anything
 * else: before the route, the address, the scope, the body and the entry
 * (C14.4, C14.5). The MCP adapter does not read the header at all.
 *
 * <p>The conformance kit's {@code SurfaceHeaderProbe} and
 * {@code ReadOnlySurfaceHeaderProbe} measure the header against the image on
 * the calls of their probe fixture: a read, a page, an absent address and a
 * stale token under the header against the MCP adapter, the names, the
 * invalid values before the route, the object, the scope, the body and the
 * arguments, the MCP adapter that ignores it, and a reader's refusal. This
 * class holds the rest of the service's surface: an argument refused, an
 * update and a withdrawal under the header, that an invalid value writes
 * nothing, the header decided before the address grammar and a method the
 * collection does not carry, and the root of the surface.
 *
 * <p>RED STATE, observed 2026-10-29, one planted violation per run: with an
 * unknown value let through like a missing one,
 * {@link #an_unknown_value_is_header_invalid_and_writes_nothing} turned red on
 * a create that answered 201; with the filter reading the prefix {@code api/}
 * instead of the first segment,
 * {@link #the_root_of_the_rest_surface_reads_the_header_too} turned red on a
 * 200 that carried the declaration.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class AssistantHeaderIT {

    private static final String HEADER = "Kumbuka-Surface";
    private static final String ASSISTANT = "assistant";
    private static final String SCOPE = SubstrateDatabaseResource.PROBE_SCOPE_SLUG;
    private static final String KEY = "decision.storage-engine";
    private static final String ADDRESS = "memory://" + SCOPE + "/decision/storage-engine";
    private static final String ITEM = API + "/" + SCOPE + "/decision/storage-engine";
    private static final String COLLECTION = API + "/" + SCOPE + "/decision";
    private static final String COUNT = "SELECT count(*) FROM memory.memory";

    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @BeforeEach
    void oneEntry() {
        SurfaceFixture.clearEntries();
        SurfaceFixture.plant(SurfaceFixture.Planted.shared(SubstrateDatabaseResource.SCOPE_ID,
            KEY, "decision", "postgres"));
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void with_the_header_rest_answers_what_the_assistant_surface_answers() {
        Response read = assistant().get(ITEM);
        assertThat(read.statusCode()).isEqualTo(200);

        Response rejected = assistant().get(COLLECTION + "?page_size=abc");
        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(body(rejected)).as("a refusal of an argument")
            .isEqualTo(Mcp.call("memory_query", args("scope", SCOPE, "selector", "decision",
                "page_size", "abc")).structured());

        String token = read.header("ETag");
        Response updated = assistant().header("If-Match", token)
            .body(fields("content", "postgres 16")).patch(ITEM);
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(body(updated)).as("update, as the entry it left reads")
            .isEqualTo(Mcp.call("memory_read", args("address", ADDRESS)).structured());

        Response withdrawn = assistant()
            .header("If-Match", updated.jsonPath().getString("conflict_token"))
            .post(ITEM + ":withdraw");
        assertThat(withdrawn.statusCode()).isEqualTo(200);
        assertThat(withdrawn.jsonPath().getList("next.call", String.class))
            .as("withdraw").allMatch(call -> call.startsWith("memory_"));
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void an_unknown_value_is_header_invalid_and_writes_nothing() {
        for (String value : List.of("mcp", "Assistant", "rest", "")) {
            long before = SurfaceFixture.countRows(COUNT);
            Response refused = call().header(HEADER, value)
                .body(fields("key", "decision.another", "type", "decision", "content", "x"))
                .post(COLLECTION);
            headerInvalid(refused, "'" + value + "'");
            assertThat(SurfaceFixture.countRows(COUNT)).as("'%s' wrote nothing", value)
                .isEqualTo(before);
        }

        long before = SurfaceFixture.countRows(COUNT);
        Response twice = call().header(HEADER, ASSISTANT).header(HEADER, ASSISTANT)
            .body(fields("key", "decision.another", "type", "decision", "content", "x"))
            .post(COLLECTION);
        headerInvalid(twice, "the header twice");
        assertThat(SurfaceFixture.countRows(COUNT)).as("twice wrote nothing").isEqualTo(before);
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void the_header_is_decided_before_the_grammar_and_a_method_not_carried() {
        headerInvalid(wrong().delete(COLLECTION), "before the route: a method not carried");
        headerInvalid(wrong().get(API + "/Not A Scope/decision"),
            "before the grammar: a scope out of it");
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void the_root_of_the_rest_surface_reads_the_header_too() {
        headerInvalid(call().header(HEADER, "bogus").get(API),
            "the root itself, where no route is served");
    }

    // -----------------------------------------------------------------------

    private static RequestSpecification assistant() {
        return call().header(HEADER, ASSISTANT);
    }

    private static RequestSpecification wrong() {
        return call().header(HEADER, "mcp");
    }

    /** {@code HEADER_INVALID} 400: the header and its one value named, and no data. */
    private static void headerInvalid(Response refused, String what) {
        assertThat(refused.statusCode()).as("%s: %s", what, refused.asString()).isEqualTo(400);
        assertThat(refused.jsonPath().getString("reason")).as(what).isEqualTo("HEADER_INVALID");
        assertThat(refused.jsonPath().getString("message")).as(what)
            .contains(HEADER).contains(ASSISTANT);
        assertThat(body(refused)).as(what + ": no data").doesNotContainKey("data");
    }

    private static Map<String, Object> body(Response response) {
        return response.jsonPath().getMap("$");
    }
}
