/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * A refusal of grammar and transport: about the call itself rather than about
 * the entry (C8.1).
 *
 * <p>Kept apart from the domain's refusals because it is decided before the
 * domain is reached: a property of the request as HTTP, of an address's
 * grammar, or of a call's arguments as the declaration states them. The
 * status of each reason is its code's ({@link RefusalCode#of(Reason)}).
 *
 * <h2>The arguments of a call</h2>
 *
 * The generic surface takes its values from a path, a header and a body, and
 * refuses there in the vocabulary of HTTP. The assistant surface takes every
 * value as a named argument of one call, so it refuses in the vocabulary of
 * arguments: one the call does not declare, one it needs and did not get, one
 * whose value is not of the declared kind. What a message is built from
 * travels as the placeholder types the declaration builds -- the argument's
 * name, its position, the names the call declares -- and the exception carries
 * no sentence: every message on either surface is worded from the refusal
 * catalogue's bundles and nothing else.
 *
 * <p>The envelope is the same one. {@code { reason, message }} with anything
 * machine-readable under {@code data} holds for every refusal on this surface,
 * whichever half produced it (DEC-0042).
 */
public class SurfaceException extends RuntimeException {

    /** The conditions of grammar and transport this service refuses on. */
    public enum Reason {

        /** The body is not the JSON this verb takes. */
        PAYLOAD_MALFORMED,

        /** The verb named in colon notation is not one this depth carries. */
        VERB_NOT_CARRIED,

        /** The call names a writing verb at an address that is truncated. */
        ADDRESS_TRUNCATED,

        /**
         * The header {@code Kumbuka-Surface} carries another value than the one
         * it takes, or arrives more than once (C14.5).
         */
        HEADER_INVALID,

        /**
         * The path goes on below one of the two names the literal paths
         * reserve, which are never a scope (C3.2). Refused before the route
         * is matched, so it names no call; the same code the address grammar
         * raises once a call is known.
         */
        ADDRESS_MALFORMED,

        /** The call names an argument it does not declare, at any level. */
        ARGUMENT_UNKNOWN,

        /** The call lacks an argument it declares as required. */
        ARGUMENT_MISSING,

        /** The call carries an argument whose value is not of the declared kind. */
        ARGUMENT_INVALID
    }

    private final transient Reason reason;
    private final transient @Nullable String allow;
    private final transient List<AssistantVerb> carried;
    private final transient @Nullable ArgumentName name;
    private final transient @Nullable ArgumentPath path;
    private final transient List<ArgumentName> accepts;

    /**
     * A refusal of the transport and nothing more: it carries no sentence of
     * its own, and its message is the reason's name. What a caller reads is
     * worded from the refusal catalogue's bundles (DEC-0043 R18).
     */
    public SurfaceException(Reason reason) {
        this(reason, null, List.of());
    }

    /**
     * @param allow what the address does offer, for the {@code Allow} header a
     *              405 is required to carry. A 405 without it refuses without
     *              saying what would have worked. Absent for a refusal that
     *              is no 405.
     * @param carried the verbs carried at the address, for the
     *              {@code data.accepts} of a 405 (C3.3); empty for a refusal
     *              that is no 405
     */
    public SurfaceException(Reason reason, @Nullable String allow, List<AssistantVerb> carried) {
        this(reason, allow, carried, null, null, List.of());
    }

    private SurfaceException(Reason reason, @Nullable String allow, List<AssistantVerb> carried,
                             @Nullable ArgumentName name, @Nullable ArgumentPath path,
                             List<ArgumentName> accepts) {
        super(reason.name());
        this.reason = reason;
        this.allow = allow;
        this.carried = List.copyOf(carried);
        this.name = name;
        this.path = path;
        this.accepts = List.copyOf(accepts);
    }

    /**
     * An argument the call does not declare, answered with the names it does
     * declare and never with the one that arrived (DEC-0043 R19): that name is
     * the caller's input, and the caller still holds it.
     *
     * @param declared the names the caller could have written at that level,
     *                 in declaration order
     */
    public static SurfaceException unknown(List<ArgumentName> declared) {
        return new SurfaceException(Reason.ARGUMENT_UNKNOWN, null, List.of(), null, null, declared);
    }

    /** A required argument absent or sent as {@code null} (DEC-0043 R17). */
    public static SurfaceException missing(ArgumentName name) {
        return new SurfaceException(Reason.ARGUMENT_MISSING, null, List.of(), name,
            ArgumentPath.of(name), List.of());
    }

    /**
     * A value not of the declared kind, named by its position and never by the
     * value sent: a refusal is logged, and a value can be content (DEC-0042).
     */
    public static SurfaceException invalid(ArgumentPath path) {
        return new SurfaceException(Reason.ARGUMENT_INVALID, null, List.of(), null, path, List.of());
    }

    public Reason reason() {
        return reason;
    }

    /** Whether the refusal concerns the arguments of a call rather than the transport. */
    public boolean concernsArguments() {
        return reason == Reason.ARGUMENT_UNKNOWN || reason == Reason.ARGUMENT_MISSING
            || reason == Reason.ARGUMENT_INVALID;
    }

    public Optional<String> allow() {
        return Optional.ofNullable(allow);
    }

    /** The verbs carried at the address a 405 refused; empty for any other refusal. */
    public List<AssistantVerb> carried() {
        return carried;
    }

    /** The argument a missing-argument refusal names. */
    public Optional<ArgumentName> name() {
        return Optional.ofNullable(name);
    }

    /** The position an argument refusal concerns, as {@code offenders} names it. */
    public Optional<ArgumentPath> path() {
        return Optional.ofNullable(path);
    }

    /** The names the call declares where an undeclared one arrived; empty otherwise. */
    public List<ArgumentName> accepts() {
        return accepts;
    }
}
