/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import ai.kumbuka.memory.domain.MemoryException;

/**
 * The catalogue of every code this service refuses with, and the HTTP status
 * each one answers (C8.5, DEC-0043 R12).
 *
 * <p><strong>A code not in this enum cannot reach a caller.</strong> Each
 * constant has its message and its remedy in the bundles {@link RefusalMessages}
 * and {@link RefusalRemedies}, under the constant's name in lower camel case;
 * {@link RefusalCatalogue} says which text belongs to which code, and
 * {@link RefusalCatalogueGuard} refuses the start when a code has no entry
 * there or an entry whose texts do not build.
 *
 * <p>The refusals raised in the service are mapped onto these codes in the two
 * {@code of} methods, each one switch without a default: a reason added to the
 * domain or to the transport is a compile error here rather than a refusal
 * that escapes as an unexpected failure. The domain's not-found class
 * collapses into {@link #NOT_FOUND} there, once, for both surfaces (DEC-0042).
 *
 * <p>The status is fixed at the code and decided nowhere else. The codes and
 * statuses of the shared table of C8.7 are those of every service; the others
 * are this service's own, each for a condition a caller acts on differently.
 */
public enum RefusalCode {

    // --- the call, decided without a scope: 400 (and the two 405s) ---------

    /** The body is not the JSON object the call takes. */
    PAYLOAD_MALFORMED(400),
    /** The address is not one this scheme can carry. */
    ADDRESS_MALFORMED(400),
    /** A writing verb at a truncated address: 405 with {@code Allow}. */
    ADDRESS_TRUNCATED(405),
    /** A method or colon verb not carried at this address: 405 with {@code Allow}. */
    VERB_NOT_CARRIED(405),
    /** {@code Kumbuka-Surface} with another value, or sent twice (C14.5). */
    HEADER_INVALID(400),
    /** A name the call does not declare, at any level (C7.8). */
    ARGUMENT_UNKNOWN(400),
    /** A mandatory argument left out or sent as null (DEC-0043 R17). */
    ARGUMENT_MISSING(400),
    /** A value outside its declared form. */
    ARGUMENT_INVALID(400),
    /** The key is not of the shape this service stores. */
    KEY_MALFORMED(400),
    /** The key carries no selector, so the entry would have no address. */
    SELECTOR_ABSENT(400),
    /** The address names one selector and the key carries another. */
    SELECTOR_MISMATCHED(400),
    /** The update names no field this verb can change. */
    UPDATE_EMPTY(400),
    /** The entry carries no content. */
    CONTENT_ABSENT(400),
    /** The content is longer than an entry may be. */
    CONTENT_OVERSIZE(400),
    PAGE_SIZE_REJECTED(400),
    CURSOR_MALFORMED(400),
    CURSOR_FOREIGN(400),
    SORT_UNDECLARED(400),

    // --- the caller ------------------------------------------------------------

    /**
     * The caller holds only the read permission of this service in the scope,
     * and the call declares another.
     */
    SCOPE_READ_ONLY(403),
    /**
     * The caller holds a permission of this service, not the one the call
     * declares, and more than the right to read.
     */
    ROLE_INSUFFICIENT(403),
    /** The token authenticated but names no subject to act as. */
    ACTOR_UNKNOWN(403),

    // --- nothing there, or nothing this caller may know is there ---------------

    /** Absent, invisible and unroutable alike, with no data (DEC-0042, C8.4). */
    NOT_FOUND(404),

    // --- the state of the scope or of the address ------------------------------

    /** A write onto an address an entry already stands at. */
    ADDRESS_OCCUPIED(409),
    /** A write into a locked scope, the permission being held. */
    SCOPE_LOCKED(409),
    /** An idempotency key spent within 24 hours on another call (C10.4). */
    IDEMPOTENCY_KEY_REUSED(409),
    /** The conflict token is not the one the entry carries now. */
    CONFLICT_TOKEN_STALE(412),
    /** A write that declares a conflict token arrived without one. */
    CONFLICT_TOKEN_MISSING(428),

    // --- the vocabulary of a visible scope: 422 --------------------------------

    /** The type is not one of the six this service carries. */
    TYPE_UNKNOWN(422),
    /** The selector is reserved for the service itself. */
    SELECTOR_RESERVED(422),
    /** The update names a field fixed for the life of the entry. */
    FIELD_IMMUTABLE(422),
    /** The provenance pointer carries a credential. */
    REFERENCE_CREDENTIAL_BEARING(422),
    /** A tag no scope declares. */
    VALUE_UNDECLARED(422),
    /** A tag the scope withdrew: it takes no new assignment. */
    VALUE_WITHDRAWN(422),

    // --- ours ------------------------------------------------------------------

    /** The session settings the read contract needs were not bound. */
    SESSION_NOT_BOUND(500),
    /** A defect of the service (C8.3, DEC-0043 R13). */
    UNEXPECTED_FAILURE(500);

    private final int status;

    RefusalCode(int status) {
        this.status = status;
    }

    /** The HTTP status this code answers with, fixed at the code. */
    public int status() {
        return status;
    }

    /**
     * The code a domain reason reaches the caller under.
     *
     * <p>No {@code default}: a reason added to the domain must be placed here,
     * and the compiler is what asks for it.
     */
    public static RefusalCode of(MemoryException.Reason reason) {
        return switch (reason) {
            // Two facts in the domain, one code on the wire: a caller able to
            // tell an empty address from a scope it may not enter could map
            // what it may not see (DEC-0042).
            case ENTRY_ABSENT, SCOPE_UNRESOLVED -> NOT_FOUND;
            case SCOPE_LOCKED -> SCOPE_LOCKED;
            case SCOPE_READ_ONLY -> SCOPE_READ_ONLY;
            case SESSION_NOT_BOUND -> SESSION_NOT_BOUND;
            case ADDRESS_MALFORMED -> ADDRESS_MALFORMED;
            case KEY_MALFORMED -> KEY_MALFORMED;
            case SELECTOR_ABSENT -> SELECTOR_ABSENT;
            case SELECTOR_RESERVED -> SELECTOR_RESERVED;
            case SELECTOR_MISMATCHED -> SELECTOR_MISMATCHED;
            case ADDRESS_OCCUPIED -> ADDRESS_OCCUPIED;
            case CONFLICT_TOKEN_MISSING -> CONFLICT_TOKEN_MISSING;
            case CONFLICT_TOKEN_STALE -> CONFLICT_TOKEN_STALE;
            case UPDATE_EMPTY -> UPDATE_EMPTY;
            case FIELD_IMMUTABLE -> FIELD_IMMUTABLE;
            case IDEMPOTENCY_KEY_REUSED -> IDEMPOTENCY_KEY_REUSED;
            case TYPE_UNKNOWN -> TYPE_UNKNOWN;
            case CONTENT_ABSENT -> CONTENT_ABSENT;
            case CONTENT_OVERSIZE -> CONTENT_OVERSIZE;
            case REFERENCE_CREDENTIAL_BEARING -> REFERENCE_CREDENTIAL_BEARING;
            case VALUE_UNDECLARED -> VALUE_UNDECLARED;
            case VALUE_WITHDRAWN -> VALUE_WITHDRAWN;
            case ARGUMENT_UNKNOWN -> ARGUMENT_UNKNOWN;
            case ARGUMENT_INVALID -> ARGUMENT_INVALID;
            case PAGE_SIZE_REJECTED -> PAGE_SIZE_REJECTED;
            case CURSOR_MALFORMED -> CURSOR_MALFORMED;
            case CURSOR_FOREIGN -> CURSOR_FOREIGN;
            case SORT_UNDECLARED -> SORT_UNDECLARED;
            case ACTOR_UNKNOWN -> ACTOR_UNKNOWN;
            case ROLE_INSUFFICIENT -> ROLE_INSUFFICIENT;
        };
    }

    /**
     * The code a refusal of grammar or transport reaches the caller under.
     *
     * <p>No {@code default}, for the same reason as above.
     */
    public static RefusalCode of(SurfaceException.Reason reason) {
        return switch (reason) {
            case PAYLOAD_MALFORMED -> PAYLOAD_MALFORMED;
            case VERB_NOT_CARRIED -> VERB_NOT_CARRIED;
            case ADDRESS_TRUNCATED -> ADDRESS_TRUNCATED;
            case HEADER_INVALID -> HEADER_INVALID;
            case ADDRESS_MALFORMED -> ADDRESS_MALFORMED;
            case ARGUMENT_UNKNOWN -> ARGUMENT_UNKNOWN;
            case ARGUMENT_MISSING -> ARGUMENT_MISSING;
            case ARGUMENT_INVALID -> ARGUMENT_INVALID;
        };
    }
}
