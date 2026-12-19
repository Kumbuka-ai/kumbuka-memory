/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.contract;

import ai.kumbuka.memory.platform.PlatformFixture;
import ai.kumbuka.memory.surface.SurfaceFixture;
import ai.kumbuka.memory.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static ai.kumbuka.memory.contract.Mcp.args;
import static ai.kumbuka.memory.surface.SurfaceFixture.API;
import static ai.kumbuka.memory.surface.SurfaceFixture.call;
import static ai.kumbuka.memory.surface.SurfaceFixture.fields;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The check order of this service's own vocabulary and grammar (C1.3,
 * DEC-0042): grammar and argument form, then the scope's visibility, then the
 * vocabulary, then the entry. A scope the caller cannot see answers
 * {@code NOT_FOUND} whatever the call gets wrong of what only the service
 * decides: a type outside the entry types, a field fixed for the life of an
 * entry. An address out of the service's grammar is refused as such, the same
 * on a visible scope as on one the caller cannot see.
 *
 * <p>The shared rule -- a create, a change and a removal on an invisible scope,
 * an undeclared argument, a page size and a cursor on one, the routes not
 * carried, the challenge without a token -- is measured by the conformance
 * kit's {@code CheckOrderConformanceProbe} and {@code PermissionBeforeLockProbe}
 * against the image. This class holds what the kit cannot name: the
 * service's entry types, its fixed fields, its address grammar and the verbs
 * it carries at an entry's address.
 *
 * <p>RED STATE, observed 2026-10-29, one planted violation per run: with the
 * type checked before the scope was resolved, the query on an invisible scope
 * answered {@code TYPE_UNKNOWN}; with the fixed fields refused before it, the
 * create answered {@code FIELD_IMMUTABLE} 422.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class VocabularyCheckOrderIT {

    private static final String INVISIBLE = SubstrateDatabaseResource.OTHER_TENANT_SCOPE_SLUG;
    private static final String VISIBLE = SubstrateDatabaseResource.PROBE_SCOPE_SLUG;
    private static final String ITEM = API + "/" + INVISIBLE + "/decision/storage-engine";
    private static final String UNKNOWN_TYPE = "no-such-type";

    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @BeforeEach
    void noEntries() {
        SurfaceFixture.clearEntries();
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void an_invisible_scope_answers_not_found_whatever_the_vocabulary_says() {
        Map<String, Map<String, Object>> overMcp = new LinkedHashMap<>();
        overMcp.put("memory_create a type outside the entry types", args("scope", INVISIBLE,
            "selector", "decision", "fields", Map.of("key", "decision.storage-engine",
                "type", UNKNOWN_TYPE, "content", "x")));
        overMcp.put("memory_query a type outside the entry types",
            args("scope", INVISIBLE, "type", UNKNOWN_TYPE));
        overMcp.put("memory_digest a type outside the entry types",
            args("scope", INVISIBLE, "types", List.of(UNKNOWN_TYPE)));
        overMcp.forEach((what, arguments) -> assertThat(
                Mcp.call(what.substring(0, what.indexOf(' ')), arguments).string("reason"))
            .as("%s over MCP", what).isEqualTo("NOT_FOUND"));

        Map<String, Supplier<Response>> overRest = new LinkedHashMap<>();
        overRest.put("create a type outside the entry types", () -> call().body(fields(
            "key", "decision.storage-engine", "type", UNKNOWN_TYPE, "content", "x"))
            .post(API + "/" + INVISIBLE + "/decision"));
        overRest.put("create naming a fixed field", () -> call().body(fields(
            "key", "decision.storage-engine", "type", "decision", "content", "x",
            "state", "draft")).post(API + "/" + INVISIBLE + "/decision"));
        overRest.put("query a type outside the entry types",
            () -> call().get(API + "/" + INVISIBLE + "/decision?type=" + UNKNOWN_TYPE));
        overRest.put("update naming a fixed field", () -> call().header("If-Match", "stale")
            .body(fields("scope", "elsewhere")).patch(ITEM));
        overRest.put("digest a type outside the entry types", () -> call()
            .body("{\"types\":[\"" + UNKNOWN_TYPE + "\"]}").post(API + "/" + INVISIBLE + ":digest"));
        overRest.forEach((what, request) -> {
            Response answer = request.get();
            assertThat(List.of(answer.statusCode(), answer.jsonPath().getString("reason")))
                .as("%s over REST: %s", what, answer.asString())
                .isEqualTo(List.of(404, "NOT_FOUND"));
        });
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void grammar_is_decided_before_the_scope_and_says_nothing_about_it() {
        Mcp.Result invisible = Mcp.call("memory_read",
            args("address", "memory://" + INVISIBLE + "/decision"));
        assertThat(invisible.string("reason")).isEqualTo("ADDRESS_MALFORMED");
        assertThat(invisible.strings("data.offenders"))
            .as("the declared name of the part that fails the grammar (C8.7)")
            .containsExactly("address");

        Mcp.Result visible = Mcp.call("memory_read",
            args("address", "memory://" + VISIBLE + "/decision"));
        assertThat(invisible.structured())
            .as("the same refusal whether the scope is visible or not")
            .isEqualTo(visible.structured());

        Response overRest = call().get(API + "/Not A Scope/decision");
        assertThat(overRest.statusCode()).as(overRest.asString()).isEqualTo(400);
        assertThat(overRest.jsonPath().getString("reason")).isEqualTo("ADDRESS_MALFORMED");
        assertThat(overRest.jsonPath().getList("data.offenders", String.class))
            .containsExactly("scope");
        assertThat(overRest.jsonPath().getString("data.attempted"))
            .as("the route stands, so the refusal names the call").isEqualTo("query");
    }

    /**
     * A verb the address of an entry does not carry names, under
     * {@code data.accepts}, exactly the verbs this service carries there, in
     * their REST names (C3.3).
     */
    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void a_verb_an_entry_does_not_carry_names_the_verbs_it_does() {
        Response put = call().body("{}").put(API + "/" + VISIBLE + "/decision/storage-engine");
        assertThat(put.statusCode()).as(put.asString()).isEqualTo(405);
        assertThat(put.jsonPath().getString("reason")).isEqualTo("VERB_NOT_CARRIED");
        assertThat(put.header("Allow")).as("the methods the route carries").isNotBlank();
        assertThat(put.jsonPath().getList("data.accepts", String.class))
            .as("the verbs carried at the address, in the REST names")
            .containsExactly("read", "update", "withdraw", "tag_attach", "tag_detach");

        Response verb = call().post(API + "/" + VISIBLE + "/decision/storage-engine:invented");
        assertThat(verb.statusCode()).isEqualTo(405);
        assertThat(verb.jsonPath().getList("data.accepts", String.class))
            .as("a colon verb the address does not carry names them too (C3.3)")
            .containsExactly("read", "update", "withdraw", "tag_attach", "tag_detach");
    }
}
