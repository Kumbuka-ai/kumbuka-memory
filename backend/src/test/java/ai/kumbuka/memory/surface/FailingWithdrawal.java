/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import ai.kumbuka.memory.domain.Memory;
import ai.kumbuka.memory.domain.Withdrawal;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

/**
 * A withdrawal implementation that fails in a way nobody foresaw.
 *
 * <p>Enabled only by the test profile that selects it. It throws after the
 * verb has resolved the scope, found the entry and checked the token — deep
 * in a path that is otherwise working — which is where an unforeseen failure
 * would come from in a real withdrawal implementation.
 *
 * <p>The failure's message and its cause's message each carry a marker, the
 * way a database's refusal carries the row it rejected. Neither may reach the
 * log or the caller.
 */
@Alternative
@ApplicationScoped
public class FailingWithdrawal implements Withdrawal {

    public static final String MESSAGE_MARKER = "marker-in-the-failure-message";
    public static final String CAUSE_MARKER = "marker-in-the-cause-message";

    @Override
    public Outcome withdraw(Memory entry) {
        throw new IllegalStateException("the withdrawal broke, " + MESSAGE_MARKER,
            new IllegalArgumentException("the row it rejected, " + CAUSE_MARKER));
    }
}
