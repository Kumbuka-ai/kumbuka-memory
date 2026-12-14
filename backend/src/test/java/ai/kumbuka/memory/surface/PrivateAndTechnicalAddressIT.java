/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import ai.kumbuka.memory.platform.PlatformFixture;
import ai.kumbuka.memory.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static ai.kumbuka.memory.surface.SurfaceFixture.API;
import static ai.kumbuka.memory.surface.SurfaceFixture.call;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A2 and A3 — what a caller may not see is indistinguishable from what is not
 * there, on both address forms and down to the bytes.
 *
 * <p>The canonical address of another tenant's scope, an absent address and
 * the scope a member of the tenant holds no grant in answer one
 * {@code NOT_FOUND}, byte for byte, as the conformance kit's
 * {@code NotFoundIdentityProbe} and {@code ScopeIsolationProbe} measure
 * against the image. This class holds what they cannot name: the technical
 * address {@code memory://<uuid>}, the private scope this service keeps per
 * tenant with its rows held per author, and the platform's own wording of the
 * refusal.
 *
 * <h2>Why byte-identical and not merely "both 404"</h2>
 *
 * A code that matches while a message differs is an oracle just the same: a
 * caller comparing two answers learns which address named something real. So
 * the comparison here is over the whole response body, and the message that
 * makes it possible is a constant rather than a format — anything interpolated
 * into it, a slug or an address or a count, would reintroduce the difference
 * the single code exists to close.
 *
 * <h2>Why the message is also read against a literal</h2>
 *
 * The comparisons below hold for ANY message, so long as both answers carry
 * the same one — including a message of this service's own invention. DEC-0042
 * collapses the class "whether a service or the router produced the answer", so
 * the class is only closed if this service spells the message the way the other
 * hop does. That is a second expectation, and it cannot be taken from the
 * artefact it checks: the literal in {@link #PLATFORM_NOT_FOUND_MESSAGE} is
 * transcribed from the platform's source by hand, never read from
 * {@code Payloads.RefusalPayload.NOT_FOUND_MESSAGE}.
 *
 * <h2>Why the technical address is probed separately every time</h2>
 *
 * It is the form where no scope is checked before the row is found. Every way
 * it can fail has to arrive at the same answer as the canonical form: a
 * foreign tenant's row is not found at all, because the policy and the ORM
 * filter both bind; another author's private row is filtered by the statement;
 * and a row in a scope this caller cannot enter is found and then refused. The
 * three take three different paths through the code and must be one answer on
 * the wire.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class PrivateAndTechnicalAddressIT {

    private static final String FOREIGN_KEY = "decision.beta-storage";
    private static final String PRIVATE_KEY = "decision.my-own-note";

    /**
     * The not-found message of the OTHER hop, transcribed by hand.
     *
     * <p>Source: {@code Kumbuka-ai/platform}, {@code origin/main} at
     * {@code 91d6a3d},
     * {@code router/src/main/java/ai/kumbuka/router/surface/RouterException.java}
     * line 35, constant {@code NOT_FOUND_MESSAGE}, read 2026-09-21.
     *
     * <p>Typed out rather than imported from
     * {@code Payloads.RefusalPayload.NOT_FOUND_MESSAGE}: an expectation read from the
     * artefact it checks expects whatever that artefact happens to say, and
     * this one exists precisely to catch the artefact drifting from the
     * platform. Its remedy is the same for all three collapsed cases, which is
     * why one text can serve them.
     */
    private static final String PLATFORM_NOT_FOUND_MESSAGE =
        "nothing is addressed here. Check the address, and that you are a member of "
            + "the scope it names.";

    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @BeforeEach
    void anEmptyTable() {
        SurfaceFixture.clearEntries();
    }

    // ==================================================================
    // A2 — another tenant
    // ==================================================================

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void a_foreign_tenants_entry_is_not_found_by_its_technical_address_byte_for_byte() {
        UUID foreign = SurfaceFixture.plant(new SurfaceFixture.Planted(
            SubstrateDatabaseResource.OTHER_TENANT_ID,
            SubstrateDatabaseResource.OTHER_TENANT_SCOPE_ID,
            false, SubstrateDatabaseResource.OTHER_TENANT_SUBJECT,
            "decision", FOREIGN_KEY, "the other estate's decision", Instant.now()));

        Response technical = call().get(API + "/" + foreign);
        Response absent = call().get(API + "/"
            + SubstrateDatabaseResource.PROBE_SCOPE_SLUG + "/decision/nothing-at-all");

        assertThat(technical.statusCode()).isEqualTo(404);
        assertThat(technical.asString())
            .as("A2: the technical address of another tenant's entry, where no scope is "
                + "checked before the row is looked for, answers exactly what an address "
                + "naming nothing answers. The row is behind a policy, and that fact does "
                + "not reach the caller")
            .isEqualTo(absent.asString());

        theMessageIsThePlatformsOwn(technical,
            "and the text those bytes carry is the platform's own. The comparison "
                + "above would hold just as well for a message this service invented, "
                + "and a caller reading one would know which hop answered");
        theMessageIsThePlatformsOwn(absent,
            "and on the address that names nothing — the answer the other two are "
                + "held against, so its own text has to be checked, not assumed");
    }

    // ==================================================================
    // A3 — another author's private entry
    // ==================================================================

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.PROBE_SUBJECT, roles = "owner")
    void a_private_entry_is_readable_by_its_author() {
        plantPrivateEntryOfTheProbeSubject();

        Response mine = call().get(API + "/"
            + SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG + "/decision/my-own-note");

        assertThat(mine.statusCode())
            .as("the other half of A3, without which the refusal below would hold just as "
                + "well against a service that answers nothing to anybody")
            .isEqualTo(200);
        assertThat(mine.jsonPath().getBoolean("fields.private")).isTrue();
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.SECOND_SUBJECT, roles = "owner")
    void another_authors_private_entry_is_not_found_on_both_address_forms_byte_for_byte() {
        UUID hers = plantPrivateEntryOfTheProbeSubject();

        Response canonical = call().get(API + "/"
            + SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG + "/decision/my-own-note");
        Response technical = call().get(API + "/" + hers);
        Response absent = call().get(API + "/"
            + SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG + "/decision/nothing-at-all");

        assertThat(canonical.statusCode()).isEqualTo(404);
        assertThat(technical.statusCode()).isEqualTo(404);

        assertThat(canonical.asString())
            .as("A3: the private scope is ONE container per tenant, so this caller sees "
                + "the scope and not the entry. The privacy sits on the row, on "
                + "owner_subject — which is why the same address means different data for "
                + "two callers, deliberately")
            .isEqualTo(absent.asString());
        assertThat(technical.asString()).isEqualTo(absent.asString());

        theMessageIsThePlatformsOwn(canonical,
            "A3 on the wire is the platform's own text too: the case reaches the "
                + "refusal by a third route, through the statement that filters the "
                + "row, and still answers in the words the router would use");
        theMessageIsThePlatformsOwn(technical, "on the technical address as well");
        theMessageIsThePlatformsOwn(absent, "and on the address that names nothing");
    }

    @Test
    @TestSecurity(user = SubstrateDatabaseResource.SECOND_SUBJECT, roles = "owner")
    void the_same_address_carries_each_callers_own_entry_in_a_private_scope() {
        plantPrivateEntryOfTheProbeSubject();
        SurfaceFixture.plant(new SurfaceFixture.Planted(
            SubstrateDatabaseResource.TENANT_ID,
            SubstrateDatabaseResource.PRIVATE_SCOPE_ID,
            true, SubstrateDatabaseResource.SECOND_SUBJECT,
            "decision", PRIVATE_KEY, "the second subject's own note", Instant.now()));

        Response mine = call().get(API + "/"
            + SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG + "/decision/my-own-note");

        assertThat(mine.statusCode()).isEqualTo(200);
        assertThat(mine.jsonPath().getString("fields.content"))
            .as("two authors' identical private keys coexist — uq_memory_private_key is "
                + "per scope AND author — and each caller reads their own at the one "
                + "address. That is the contract, not a collision")
            .isEqualTo("the second subject's own note");
    }

    /**
     * The {@code message} of one refusal, against the transcribed literal.
     *
     * <p>Held in one place because the expectation is one expectation: three
     * answers on two address forms, and the text is the same for every one of
     * them or the class is not collapsed.
     */
    private static void theMessageIsThePlatformsOwn(Response answer, String as) {
        assertThat(answer.jsonPath().getString("message"))
            .as(as)
            .isEqualTo(PLATFORM_NOT_FOUND_MESSAGE);
    }

    private static UUID plantPrivateEntryOfTheProbeSubject() {
        return SurfaceFixture.plant(new SurfaceFixture.Planted(
            SubstrateDatabaseResource.TENANT_ID,
            SubstrateDatabaseResource.PRIVATE_SCOPE_ID,
            true, SubstrateDatabaseResource.PROBE_SUBJECT,
            "decision", PRIVATE_KEY, "the probe subject's own note", Instant.now()));
    }
}
