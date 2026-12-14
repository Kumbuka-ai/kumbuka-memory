/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * R8 — the acting identity is the token's subject, and the audience is
 * checked; the service does not start otherwise.
 *
 * <h2>Why this matters more here than in a service that only records an author</h2>
 *
 * The principal is written into {@code owner_subject} AND compared against it
 * on every read of a private entry. An unpinned principal therefore does not
 * merely record the wrong name: it makes the owner check compare two different
 * kinds of name, so the write succeeds, the read returns nothing, and the
 * whole thing reads as missing data.
 *
 * <p>The core carries the same guard because the pin shipped mis-pathed once
 * and nothing noticed until somebody looked at a row.
 *
 * <h2>What is held here, and what the conformance kit holds</h2>
 *
 * The shipped configuration -- the principal pinned to the subject, the
 * audience set from its variable -- and that the guard runs at the start are
 * held by {@code IdentityConfigurationGuardProbe} of the conformance kit. What
 * stays here is the guard's own behaviour, which only its unit test can show:
 * each configuration it refuses, observed refusing, and the two it lets start.
 */
class IdentityStartRefusalTest {

    @Test
    void a_principal_resolved_from_anything_but_the_subject_refuses_the_start() {
        assertThatThrownBy(() -> IdentityConfigurationGuard.verify(configOf(
                IdentityConfigurationGuard.PRINCIPAL_CLAIM_KEY, "preferred_username",
                IdentityConfigurationGuard.AUDIENCE_KEY, "https://platform.kumbuka.ai/mcp")))
            .as("RED STATE, observed: a principal resolved from a claim other than the "
                + "subject must refuse the start")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(IdentityConfigurationGuard.PRINCIPAL_CLAIM_KEY)
            .as("and the message says why, because an operator reading it has to decide "
                + "between changing the value and changing the realm")
            .hasMessageContaining("private entry");
    }

    @Test
    void an_absent_principal_claim_refuses_the_start_too() {
        assertThatThrownBy(() -> IdentityConfigurationGuard.verify(configOf(
                IdentityConfigurationGuard.AUDIENCE_KEY, "https://platform.kumbuka.ai/mcp")))
            .isInstanceOf(IllegalStateException.class)
            .as("absent is not a weaker form of wrong: unset is exactly the state in "
                + "which Quarkus falls through to preferred_username")
            .hasMessageContaining(IdentityConfigurationGuard.PRINCIPAL_CLAIM_KEY);
    }

    @Test
    void an_unset_audience_refuses_the_start_because_unset_means_unchecked() {
        assertThatThrownBy(() -> IdentityConfigurationGuard.verify(configOf(
                IdentityConfigurationGuard.PRINCIPAL_CLAIM_KEY, "sub")))
            .isInstanceOf(IllegalStateException.class)
            .as("an unset audience does not fail in Quarkus — it means the audience is "
                + "not validated at all, so a token minted for any other resource would "
                + "be accepted, with a clean start and no error")
            .hasMessageContaining(IdentityConfigurationGuard.AUDIENCE_KEY);
    }

    @Test
    void a_pinned_principal_with_an_audience_starts() {
        assertThatCode(() -> IdentityConfigurationGuard.verify(configOf(
                IdentityConfigurationGuard.PRINCIPAL_CLAIM_KEY, "sub",
                IdentityConfigurationGuard.AUDIENCE_KEY, "https://platform.kumbuka.ai/mcp")))
            .as("the other half: without it every refusal above would hold just as well "
                + "against a guard that refuses everything")
            .doesNotThrowAnyException();
    }

    @Test
    void a_disabled_bearer_tenant_stands_the_guard_down() {
        assertThatCode(() -> IdentityConfigurationGuard.verify(configOf(
                IdentityConfigurationGuard.TENANT_ENABLED_KEY, "false")))
            .as("a disabled tenant validates no token, so there is no principal to pin "
                + "and no audience to check; asserting about one would be asserting about "
                + "a surface that is not there. The default is true, so silence never "
                + "disarms the guard")
            .doesNotThrowAnyException();
    }

    private static Config configOf(String... namesAndValues) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            properties.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return new SmallRyeConfigBuilder()
            .withSources(new PropertiesConfigSource(properties, "the probe's own", 100))
            .build();
    }
}
