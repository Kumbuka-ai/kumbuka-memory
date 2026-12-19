/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The image the black-box probes of the conformance kit start is the image
 * that ships.
 *
 * <p>The pipeline builds the shipped image from {@code Dockerfile} only after
 * {@code mvn verify}, with the tested build passed as the named context
 * {@code app}. The probes run inside verify, so they build their own image
 * from {@code src/test/docker/Dockerfile} with {@code target/quarkus-app} as
 * the build context (settings.Image of the guard profile). That file is the
 * final stage of {@code Dockerfile} with {@code --from=app /} written as the
 * build context; this test holds the two stages equal, instruction for
 * instruction, so that a change of the shipped runtime that is not made in
 * the probe image fails here instead of leaving the probes measuring an image
 * nobody ships.
 */
class ProbeImageDockerfileTest {

    private static final Path SHIPPED = Path.of("Dockerfile");
    private static final Path PROBED = Path.of("src/test/docker/Dockerfile");

    @Test
    void the_probe_image_is_the_final_stage_of_the_shipped_image() throws IOException {
        List<String> shipped = finalStage(SHIPPED).stream()
            .map(instruction -> instruction.replace("--from=app /", ""))
            .toList();

        assertThat(finalStage(PROBED))
            .as("the instructions of the final stage of " + PROBED + ", against those of " + SHIPPED
                + " with the named context app read as the build context")
            .isNotEmpty()
            .containsExactlyElementsOf(shipped);
    }

    /** The instructions from the last FROM on, without comments and blank lines, whitespace collapsed. */
    private static List<String> finalStage(Path dockerfile) throws IOException {
        List<String> instructions = Files.readAllLines(dockerfile, StandardCharsets.UTF_8).stream()
            .map(String::strip)
            .filter(line -> !line.isEmpty() && !line.startsWith("#"))
            .map(line -> line.replaceAll("\\s+", " "))
            .toList();
        int from = -1;
        for (int i = 0; i < instructions.size(); i++) {
            if (instructions.get(i).startsWith("FROM ")) {
                from = i;
            }
        }
        assertThat(from).as(dockerfile + " carries a FROM").isNotNegative();
        return instructions.subList(from, instructions.size());
    }
}
