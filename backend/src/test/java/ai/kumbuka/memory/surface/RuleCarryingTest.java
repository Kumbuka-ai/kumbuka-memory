/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The kinds of object of this service that carry rules for their readers, as
 * the declaration names them under {@code rule_carrying} (C5.8).
 *
 * <p>The expectation is written here by hand from the clause of the service
 * contract (platform-specs code-conventions/service-contract.md, C5.8 as of
 * 2026-12-14), which names memory's three: an entry of type constraint, an
 * entry of type convention, and the digest. It is never read off
 * {@link SurfaceDeclaration#RULE_CARRYING}: a check against the constant
 * would pass whatever the constant held.
 */
class RuleCarryingTest {

    /** C5.8, for memory: the kind, a colon and the type where only some types carry rules. */
    private static final List<String> FROM_THE_CONTRACT =
        List.of("entry:constraint", "entry:convention", "digest");

    @Test
    void the_declaration_names_the_three_rule_carrying_kinds_of_the_contract() {
        assertThat(SurfaceDeclaration.RULE_CARRYING)
            .as("the rule-carrying kinds memory declares (C5.8), in the contract's order; "
                + "a missing delivery record (C28.2) is no reason for a shorter list")
            .containsExactlyElementsOf(FROM_THE_CONTRACT);
    }
}
