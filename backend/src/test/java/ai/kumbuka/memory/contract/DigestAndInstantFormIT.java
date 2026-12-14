/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.contract;

import ai.kumbuka.memory.CounterProbe;
import ai.kumbuka.memory.platform.PlatformFixture;
import ai.kumbuka.memory.surface.SurfaceFixture;
import ai.kumbuka.memory.tenancy.SubstrateDatabaseResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static ai.kumbuka.memory.contract.Mcp.args;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the answers the conformance kit does not ask for are written (C7.2,
 * C7.3): a member with no value is absent, and an instant is ISO-8601 in UTC,
 * to the microsecond at most.
 *
 * <p>The kit's {@code SerialisationProbe} walks the answers of the calls of
 * its probe fixture and of the protocol against the image: an object, a page,
 * a stale-token refusal, a not-found refusal, a removal, {@code initialize},
 * {@code tools/list}, {@code ping} and the answer to a request that is no
 * JSON. This class walks the one answer of the service it does not reach, the
 * digest, on both surfaces, and asks the service's own mapper for the form of
 * an instant finer than the store keeps, which no answer can carry.
 *
 * <p>The red run, observed on 2026-10-28 against the tree before this change:
 * every entry answer without a reference carried {@code "reference": null},
 * and the service's mapper wrote an instant with all nine digits of its
 * nanoseconds.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
@TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
@CounterProbe
class DigestAndInstantFormIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SCOPE = SubstrateDatabaseResource.PROBE_SCOPE_SLUG;
    private static final Pattern INSTANT = Pattern.compile(
        "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?Z");
    private static final List<String> INSTANT_MEMBERS = List.of("created_at", "updated_at");

    /** The service's own mapper, as every answer is written with it. */
    @Inject ObjectMapper service;

    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @BeforeEach
    void empty() {
        SurfaceFixture.clearEntries();
    }

    @Test
    void a_digest_carries_no_null_member_on_either_surface() throws Exception {
        Mcp.Result created = Mcp.call("memory_create", args("scope", SCOPE,
            "selector", "decision", "fields", Map.of("key", "decision.serialised",
                "type", "decision", "content", "written without a reference")));
        assertThat(created.isError()).as("the create succeeded: %s", created).isFalse();

        List<String> answers = new ArrayList<>();
        answers.add(Mcp.call("memory_digest", args("scope", SCOPE)).json().prettify());
        answers.add(SurfaceFixture.call().body("{}")
            .post(SurfaceFixture.API + "/" + SCOPE + ":digest").asString());

        List<String> offences = new ArrayList<>();
        for (String answer : answers) {
            walk(JSON.readTree(answer), "$", offences);
        }
        assertThat(offences).as("members with no value, and instants of another form")
            .isEmpty();
        assertThat(answers).as("each digest carried the entry, so an entry was walked at all")
            .allSatisfy(a -> assertThat(a).contains("decision.serialised"));
    }

    @Test
    void an_instant_is_written_to_the_microsecond_in_utc() throws Exception {
        assertThat(service.writeValueAsString(Instant.parse("2026-10-28T19:03:49.123456789Z")))
            .as("an instant to the nanosecond is written to the microsecond, in UTC; "
                + "Jackson's own serializer would write all nine digits")
            .isEqualTo("\"2026-10-28T19:03:49.123456Z\"");
    }

    private static void walk(JsonNode node, String path, List<String> offences) {
        if (node.isNull()) {
            offences.add(path + " is null");
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> member : node.properties()) {
                String at = path + "." + member.getKey();
                if (INSTANT_MEMBERS.contains(member.getKey()) && member.getValue().isTextual()
                        && !INSTANT.matcher(member.getValue().asText()).matches()) {
                    offences.add(at + " is " + member.getValue().asText());
                }
                walk(member.getValue(), at, offences);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                walk(node.get(i), path + "[" + i + "]", offences);
            }
        }
    }
}
