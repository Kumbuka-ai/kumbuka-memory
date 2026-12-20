/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.tenancy;

import ai.kumbuka.memory.contract.Mcp;
import ai.kumbuka.memory.platform.PlatformFixture;
import ai.kumbuka.memory.surface.SurfaceFixture;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static ai.kumbuka.memory.contract.Mcp.args;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A tenant resolver that fails, on both surfaces.
 *
 * <p>The request filter asks the resolver before either adapter runs. A
 * technical failure there, such as the tenant directory's database being out
 * of reach, is no refusal of the request: it binds nothing and lets the
 * request run on, the next access to the tenant asks the resolver again, and
 * the failure that reaches the adapter there is answered as an unexpected
 * failure (C8.3): {@code UNEXPECTED_FAILURE} 500 with a fresh reference and
 * the call on REST, a tool error on MCP. A refusal of the resolver, a
 * {@code WebApplicationException}, is still answered at the HTTP boundary.
 * Once the resolver answers again, the next request runs under the tenant,
 * and after every one of these requests the thread that served it carries no
 * binding.
 *
 * <p>RED STATE, observed 2026-12-20 in the check of the commit that adds this
 * class, with the copy of the filter of kit 0.1.4: the filter let the
 * resolver's failure out before the adapters, so
 * {@link #over_rest_a_failing_resolver_answers_unexpected_failure_with_the_call}
 * found null under {@code data.attempted} where {@code "read"} was due, and
 * {@link #over_mcp_a_failing_resolver_answers_a_tool_error} found HTTP 500
 * where a JSON-RPC answer with status 200 was due.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
@TestProfile(ResolverFailureIT.FailingResolver.class)
class ResolverFailureIT {

    /** A resolver that fails on a switch, and a context that counts what it binds. */
    public static class FailingResolver implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(FailingTenantResolver.class, TenantThreadWitness.class);
        }

        @Override
        public Map<String, String> getConfigOverrides() {
            // A second application in one test JVM: let the OS choose its port
            // rather than race the previous one for the fixed test port.
            return Map.of("quarkus.http.test-port", "0");
        }
    }

    private static final String SCOPE = SubstrateDatabaseResource.PROBE_SCOPE_SLUG;
    private static final String KEY = "convention.branch-names";
    private static final String CONTENT = "feature/<slug>";
    private static final String ADDRESS = "memory://" + SCOPE + "/convention/branch-names";
    private static final String ROUTE = SurfaceFixture.API + "/" + SCOPE + "/convention/branch-names";

    private static final String UUID_FORM =
        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Inject TenantThreadWitness witness;

    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @BeforeEach
    void oneEntry() {
        FailingTenantResolver.fail(FailingTenantResolver.Failure.NONE);
        SurfaceFixture.clearEntries();
        SurfaceFixture.plant(SurfaceFixture.Planted.shared(SubstrateDatabaseResource.SCOPE_ID,
            KEY, "convention", CONTENT));
        witness.reset();
    }

    @AfterEach
    void switchOff() {
        FailingTenantResolver.fail(FailingTenantResolver.Failure.NONE);
    }

    // -----------------------------------------------------------------------
    // (a) REST: a technical failure of the resolver is an unexpected failure
    // -----------------------------------------------------------------------

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void over_rest_a_failing_resolver_answers_unexpected_failure_with_the_call() {
        FailingTenantResolver.fail(FailingTenantResolver.Failure.TECHNICAL);

        Response first = SurfaceFixture.call().get(ROUTE);
        Response second = SurfaceFixture.call().get(ROUTE);

        assertThat(first.statusCode()).as(first.asString()).isEqualTo(500);
        assertThat(first.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        assertThat(first.jsonPath().getString("data.attempted"))
            .as("the call the request made, as the REST surface names it")
            .isEqualTo("read");
        String reference = first.jsonPath().getString("data.reference");
        assertThat(reference).as("the reference to report").matches(UUID_FORM);
        assertThat(first.asString())
            .as("the failure's message stays in the service")
            .doesNotContain(FailingTenantResolver.DEFECT);
        assertThat(second.jsonPath().getString("data.reference"))
            .as("each failure has a reference of its own")
            .matches(UUID_FORM)
            .isNotEqualTo(reference);
        assertThreadLeftEmpty();
    }

    // -----------------------------------------------------------------------
    // (b) MCP: the same failure is a tool error, not a failure of the transport
    // -----------------------------------------------------------------------

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void over_mcp_a_failing_resolver_answers_a_tool_error() {
        FailingTenantResolver.fail(FailingTenantResolver.Failure.TECHNICAL);

        Response first = toolCall("memory_read", args("address", ADDRESS));
        Response second = toolCall("memory_read", args("address", ADDRESS));

        assertThat(first.statusCode())
            .as("a JSON-RPC answer, not a failure of the transport: %s", first.asString())
            .isEqualTo(200);
        JsonPath answer = first.jsonPath();
        assertThat(answer.getString("error")).as("no error of the request").isNull();
        assertThat(answer.getBoolean("result.isError")).as("a tool error").isTrue();
        assertThat(answer.getString("result.structuredContent.reason"))
            .isEqualTo("UNEXPECTED_FAILURE");
        assertThat(answer.getString("result.structuredContent.data.attempted"))
            .isEqualTo("memory_read");
        String reference = answer.getString("result.structuredContent.data.reference");
        assertThat(reference).as("the reference to report").matches(UUID_FORM);
        assertThat(first.asString())
            .as("the failure's message stays in the service")
            .doesNotContain(FailingTenantResolver.DEFECT);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.jsonPath().getString("result.structuredContent.data.reference"))
            .as("each failure has a reference of its own")
            .matches(UUID_FORM)
            .isNotEqualTo(reference);
        assertThreadLeftEmpty();
    }

    // -----------------------------------------------------------------------
    // (c) A refusal of the resolver stays the refusal at the HTTP boundary
    // -----------------------------------------------------------------------

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void a_refusing_resolver_is_still_refused_with_401_on_both_surfaces() {
        FailingTenantResolver.fail(FailingTenantResolver.Failure.REFUSAL);

        Response rest = SurfaceFixture.call().get(ROUTE);
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(401);
        assertThreadLeftEmpty();

        witness.reset();
        Response mcp = toolCall("memory_read", args("address", ADDRESS));
        assertThat(mcp.statusCode()).as(mcp.asString()).isEqualTo(401);
        assertThreadLeftEmpty();
    }

    // -----------------------------------------------------------------------
    // (d) Recovery: once the resolver answers, the next request has its tenant
    // -----------------------------------------------------------------------

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void after_a_failure_the_next_request_runs_under_the_tenant() {
        FailingTenantResolver.fail(FailingTenantResolver.Failure.TECHNICAL);
        assertThat(SurfaceFixture.call().get(ROUTE).statusCode()).isEqualTo(500);
        assertThat(toolCall("memory_read", args("address", ADDRESS))
            .jsonPath().getBoolean("result.isError")).isTrue();
        assertThreadLeftEmpty();

        FailingTenantResolver.fail(FailingTenantResolver.Failure.NONE);
        witness.reset();

        Response rest = SurfaceFixture.call().get(ROUTE);
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(200);
        assertThat(rest.jsonPath().getString("fields.content")).isEqualTo(CONTENT);
        assertThat(witness.anyBound())
            .as("the request filter bound the tenant once the resolver answered")
            .isTrue();
        assertThreadLeftEmpty();

        witness.reset();
        Mcp.Result read = Mcp.call("memory_read", args("address", ADDRESS));
        assertThat(read.isError()).as("%s", read).isFalse();
        assertThat(read.string("fields.content")).isEqualTo(CONTENT);
        assertThat(witness.anyBound()).isTrue();
        assertThreadLeftEmpty();
    }

    // -----------------------------------------------------------------------

    private static Response toolCall(String tool, Map<String, Object> arguments) {
        return Mcp.rpc("tools/call", Map.of("name", tool, "arguments", arguments));
    }

    /** (e) The thread that served the request carries no binding after it. */
    private void assertThreadLeftEmpty() {
        assertThat(witness.leftOpen())
            .as("no thread carries a binding of the request after its response")
            .isEmpty();
    }
}
