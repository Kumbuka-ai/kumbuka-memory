/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

/**
 * One call the caller may make on an object from the state it is now in.
 *
 * <p>Computed for the calling identity, from the object's state and what the
 * platform's read contract says this caller may do in its scope — the same
 * answer that permits and refuses the call itself. A second table
 * kept only for the answer would drift from the one that decides what
 * succeeds, and a listed call that is then refused is exactly what the rule
 * exists to prevent.
 *
 * <p>Not a value of the object: two callers reading the same entry see
 * different lists, so it travels beside {@code fields} and never inside it.
 *
 * @param call what to send, with the complete address, ready to be handed back
 * @param does one sentence saying what it does
 */
public record NextStep(String call, String does) {
}
