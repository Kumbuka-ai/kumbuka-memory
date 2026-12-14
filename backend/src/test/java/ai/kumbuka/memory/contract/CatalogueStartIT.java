/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.contract;

import ai.kumbuka.memory.surface.CatalogueWithAGap;
import ai.kumbuka.memory.surface.PlatformLog;
import ai.kumbuka.memory.tenancy.SubstrateDatabaseResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.junit.main.LaunchResult;
import io.quarkus.test.junit.main.QuarkusMainLauncher;
import io.quarkus.test.junit.main.QuarkusMainTest;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A real start of the application, refused because the refusal catalogue
 * leaves out a code the service answers with (C8.5, DEC-0043).
 *
 * <p>The application is started whole — database, migrations, every other
 * start check — with one difference: the catalogue the start is checked
 * against lacks one entry. It must not come up, and what it says on the way
 * down must name the problem, so that the failure observed here is this one
 * and not a database that was not there.
 */
@QuarkusMainTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
@TestProfile(CatalogueStartIT.AGapInTheCatalogue.class)
class CatalogueStartIT {

    /** The service as it is, but checked against a catalogue with a gap. */
    public static class AGapInTheCatalogue implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(CatalogueWithAGap.class);
        }

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.http.port", "0", "quarkus.http.test-port", "0");
        }
    }

    @Test
    void the_application_does_not_start_and_names_the_incomplete_catalogue(
            QuarkusMainLauncher launcher) {
        LaunchResult started = launcher.launch();

        String said = started.getOutput() + "\n" + started.getErrorOutput();
        assertThat(started.exitCode())
            .as("a code the service answers with is not in the catalogue, so the "
                + "application does not start. It said:%n%s", said)
            .isNotZero();
        // The line names the problem by its constant and carries no free text
        // (DEC-0051): which code is left out stays in the exception.
        assertThat(said)
            .as("and it names the problem, so that this failure is told apart from any "
                + "other a start can have")
            .contains("start refused: "
                + PlatformLog.StartProblem.REASON_CATALOGUE_INCOMPLETE);
    }
}
