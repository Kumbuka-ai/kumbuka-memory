/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

import org.jspecify.annotations.Nullable;

/**
 * The idempotency key a {@code create} carries, or that it carries none
 * (C10.4).
 *
 * <p>Two cases and no third: a key the caller chose, and no key. No key is
 * only the header left out on REST and the argument left out or
 * {@code null} on MCP. A key sent empty is a key of the wrong form and is
 * refused ({@link #wellFormed}).
 *
 * <p>What arrives as sent differs by surface. On MCP the key is a JSON
 * string and is held with its spaces: a key of spaces is 1 to 255 printable
 * characters and is a key. On REST the key is the value of the
 * {@code Idempotency-Key} header, and a field value carries no leading or
 * trailing whitespace (RFC 9110, section 5.5): a header of only spaces is the
 * empty value and is refused with {@code ARGUMENT_INVALID} as the empty key
 * is. Nothing here trims a key; it holds what the surface hands over.
 */
public sealed interface IdempotencyKey {

    /** The caller chose a key. */
    record Given(String value) implements IdempotencyKey {
    }

    /** The caller chose none, and every arrival of the call is a call. */
    record NotGiven() implements IdempotencyKey {
    }

    /** The one instance of the absent case; it carries nothing to distinguish. */
    IdempotencyKey NONE = new NotGiven();

    /** The longest key a ledger holds (C10.4). */
    int MAX_LENGTH = 255;

    /** The key an argument or a header carries, absent or present. */
    static IdempotencyKey of(@Nullable String value) {
        return value == null ? NONE : new Given(value);
    }

    /**
     * Whether a key is of the form the contract gives a key: 1 to
     * {@value #MAX_LENGTH} printable ASCII characters (C10.4). The absent key
     * has no form to hold.
     */
    default boolean wellFormed() {
        if (!(this instanceof Given given)) {
            return true;
        }
        String value = given.value();
        return !value.isEmpty() && value.length() <= MAX_LENGTH
            && value.chars().allMatch(c -> c >= 0x20 && c <= 0x7e);
    }
}
