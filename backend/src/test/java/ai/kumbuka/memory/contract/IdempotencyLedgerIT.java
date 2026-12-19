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

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ledger behind the idempotency key of {@code create} (C10.4, C8.7, C8.8),
 * where it reaches past the wire.
 *
 * <p>The rule on the wire -- a repeat answers the first result while it
 * stands, other values and a first result that is gone are refused with
 * {@code IDEMPOTENCY_KEY_REUSED} 409, one key on both surfaces, another
 * caller's key another key, a key of 256 characters refused -- is measured by
 * the conformance kit's {@code IdempotencyProbe} against the image. This class
 * holds what needs the ledger's rows: a key is held for 24 hours, refused
 * within them and free after them, its row replaced in place; and a create
 * without a key spends none. It holds as well the edge of the form the probe
 * does not send: a key sent empty is refused on both surfaces, a header of
 * spaces arrives empty, and a key of spaces on MCP is a key. The refusal
 * carries the marked key nowhere (C8.8), which is where
 * {@code RefusalValueConformanceIT} finds {@code IDEMPOTENCY_KEY_REUSED}
 * raised.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
@TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
class IdempotencyLedgerIT {

    /** The marked value: a key no answer may repeat. */
    static final String MARK = "zz-marked-key-4711";

    private static final String SCOPE = SubstrateDatabaseResource.PROBE_SCOPE_SLUG;
    private static final String COLLECTION = SurfaceFixture.API + "/" + SCOPE + "/decision";
    private static final String HEADER = "Idempotency-Key";
    private static final String ENTRIES = "SELECT count(*) FROM memory.memory";

    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @BeforeEach
    void emptyStore() {
        SurfaceFixture.clearEntries();
        SurfaceFixture.run("DELETE FROM memory.idempotency_key");
    }

    @Test
    void over_rest_a_key_older_than_24_hours_is_free_again() {
        Response first = restCreate(MARK, "the first text");
        SurfaceFixture.call().header("If-Match", first.header("ETag"))
            .post(SurfaceFixture.API + "/" + SCOPE + "/decision/storage-engine:withdraw");
        Response within = restCreate(MARK, "the first text");
        assertReused(within.statusCode(), within.jsonPath().getMap("$"), within.asString());

        SurfaceFixture.run("UPDATE memory.idempotency_key "
            + "SET first_seen_at = first_seen_at - interval '25 hours'");

        Response again = restCreate(MARK, "the first text");
        assertThat(again.statusCode()).as(again.asString()).isEqualTo(201);
        assertThat(SurfaceFixture.countRows(ENTRIES)).isEqualTo(1);
        assertThat(SurfaceFixture.countRows("SELECT count(*) FROM memory.idempotency_key"))
            .as("the expired row is replaced in place, not joined by a second")
            .isEqualTo(1);
    }

    @Test
    void without_a_key_a_repeat_answers_as_before() {
        Response first = SurfaceFixture.call()
            .body(SurfaceFixture.fields("key", "decision.storage-engine", "type", "decision",
                "content", "the first text"))
            .post(COLLECTION);
        Response repeat = SurfaceFixture.call()
            .body(SurfaceFixture.fields("key", "decision.storage-engine", "type", "decision",
                "content", "the first text"))
            .post(COLLECTION);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(repeat.statusCode()).isEqualTo(409);
        assertThat(repeat.jsonPath().getString("reason")).isEqualTo("ADDRESS_OCCUPIED");
        assertThat(SurfaceFixture.countRows("SELECT count(*) FROM memory.idempotency_key"))
            .as("a create without a key spends none").isZero();
    }

    /**
     * A key sent empty is a key of the wrong form, not an absent one (C10.4):
     * absent is only the header left out on REST and the argument left out or
     * {@code null} on MCP. A key of 0 characters is outside 1 to 255 and is
     * refused with {@code ARGUMENT_INVALID}, and nothing is written.
     */
    @Test
    void over_rest_an_empty_key_is_refused_as_invalid() {
        Response answer = restCreate("", "the first text");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(400);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString())
            .isEqualTo("ARGUMENT_INVALID");
        assertThat(SurfaceFixture.countRows(ENTRIES)).as("nothing is laid down").isZero();
        assertThat(SurfaceFixture.countRows("SELECT count(*) FROM memory.idempotency_key"))
            .as("and no key is spent").isZero();
    }

    @Test
    void over_mcp_an_empty_key_is_refused_as_invalid() {
        Mcp.Result answer = mcpCreate("");
        assertThat(answer.isError()).as("%s", answer).isTrue();
        assertThat(answer.reason()).as("%s", answer).isEqualTo("ARGUMENT_INVALID");
        assertThat(SurfaceFixture.countRows(ENTRIES)).as("nothing is laid down").isZero();
        assertThat(SurfaceFixture.countRows("SELECT count(*) FROM memory.idempotency_key"))
            .as("and no key is spent").isZero();
    }

    /**
     * A key of three spaces is three printable ASCII characters (0x20 is
     * printable), so it is a key: held as sent, neither dropped nor trimmed,
     * and a repeat under it answers the first result. Sent on MCP, where an
     * argument carries its value whole.
     */
    @Test
    void over_mcp_a_key_of_spaces_is_held_and_a_repeat_answers_the_first_result() {
        String spaces = "   ";
        Mcp.Result first = mcpCreate(spaces);
        Mcp.Result repeat = mcpCreate(spaces);

        assertThat(first.isError()).as("%s", first).isFalse();
        assertThat(repeat.isError())
            .as("a repeat under a held key answers the first result, not ADDRESS_OCCUPIED: %s",
                repeat)
            .isFalse();
        assertThat(repeat.structured().get("address"))
            .isEqualTo(first.structured().get("address"));
        assertThat(repeat.structured().get("conflict_token"))
            .isEqualTo(first.structured().get("conflict_token"));
        assertThat(SurfaceFixture.countRows(ENTRIES)).isEqualTo(1);
        assertThat(SurfaceFixture.countRows("SELECT count(*) FROM memory.idempotency_key "
            + "WHERE idempotency_key = '" + spaces + "'"))
            .as("the key is held as sent, untrimmed").isEqualTo(1);
    }

    /**
     * A header value carries no leading or trailing whitespace (RFC 9110,
     * section 5.5), so a header of spaces arrives empty and is refused as the
     * empty key is.
     */
    @Test
    void over_rest_a_header_of_spaces_arrives_empty_and_is_refused_as_invalid() {
        Response answer = restCreate("   ", "the first text");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(400);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString())
            .isEqualTo("ARGUMENT_INVALID");
        assertThat(SurfaceFixture.countRows(ENTRIES)).as("nothing is laid down").isZero();
    }

    // ======================================================================
    // The calls and the check
    // ======================================================================

    private static Mcp.Result mcpCreate(String key) {
        return Mcp.call("memory_create", Mcp.args("scope", SCOPE, "selector", "decision",
            "fields", Map.of("key", "decision.storage-engine", "type", "decision",
                "content", "the first text"),
            "idempotency_key", key));
    }

    private static Response restCreate(String key, String content) {
        return SurfaceFixture.call().header(HEADER, key)
            .body(SurfaceFixture.fields("key", "decision.storage-engine", "type", "decision",
                "content", content))
            .post(COLLECTION);
    }

    /** The refusal of C8.7: 409, the code, nothing in data beyond attempted, no mark. */
    private static void assertReused(int status, Map<String, Object> envelope, String text) {
        assertThat(status).as(text).isEqualTo(409);
        assertThat(envelope.get("reason")).as(text).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        Object data = envelope.get("data");
        if (data instanceof Map<?, ?> members) {
            assertThat(members.keySet().stream().map(String::valueOf).toList())
                .as("no data beyond attempted (C8.7)").isSubsetOf("attempted");
        }
        assertThat(text).as("the key is the caller's value and is never repeated (C8.8)")
            .doesNotContain(MARK);
    }
}
