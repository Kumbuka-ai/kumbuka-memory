/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import io.quarkus.qute.TemplateException;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The texts of every code of {@link RefusalCode}: its message and its remedy
 * (DEC-0043), and the calls the remedy names.
 *
 * <h2>The texts are in the bundles, and this table says which belongs where</h2>
 *
 * A code's message is the text of {@link RefusalMessages} and its remedy the
 * text of {@link RefusalRemedies}, both under the code in lower camel
 * case. What this table holds is the mapping from a code to those two
 * methods, with the facts each is filled with. A sentence produced inside the
 * service never reaches a caller, in whole or in part: the domain's refusals
 * carry no sentence at all, and a fact is one of the placeholder types the
 * declaration builds -- a call, an argument, a position, a bound -- never a
 * value the caller sent (DEC-0043 R18).
 *
 * <h2>Steps are named in the vocabulary of the surface</h2>
 *
 * A remedy never names a call literally. It names a step -- {@code {read}},
 * {@code {update}} -- and the step is filled with the call's {@link VerbName}.
 *
 * <h2>Complete, or the service does not start</h2>
 *
 * {@link #requireComplete} walks every code of {@link RefusalCode} -- the
 * codes every refusal the service raises is mapped onto, by switches the
 * compiler holds complete -- and refuses when one has no entry here, or when
 * an entry's texts cannot be built. A code not in the table could only be
 * worded by improvising, and an improvised refusal is the thing the table
 * exists to prevent; so {@link RefusalCatalogueGuard} refuses the start
 * instead (C8.5).
 */
public final class RefusalCatalogue {

    /** The bundle names, which are the names of their files under messages/. */
    public static final String MESSAGE_BUNDLE = "refusal";
    public static final String REMEDY_BUNDLE = "remedy";

    private static final Map<RefusalCode, Entry> DECLARED = declare();

    private RefusalCatalogue() {
    }

    /** Where a code can be returned. */
    public enum Reach {

        /** On the assistant surface, and on the generic one wherever it arises there. */
        BOTH,

        /**
         * On the generic surface only. Declared all the same, so that the
         * catalogue covers every reason the service can raise; arriving on the
         * assistant surface it is a defect, and is answered as one.
         */
        GENERIC
    }

    /**
     * What a refusal's texts are filled with. Every member is a placeholder
     * type the declaration builds; a member a text needs and the refusal did
     * not supply refuses to build, because a half-filled message reads as
     * finished, which is worse than none.
     *
     * <p>A member is absent where the refusal does not concern it; its
     * accessor refuses to answer then, for the reason above.
     *
     * @param call      the call refused; absent for a refusal of the transport
     * @param name      the argument it concerns, where it concerns one
     * @param path      the position of the value it concerns, where it concerns one
     * @param arguments the names the call declares, where an undeclared one arrived
     */
    public record Facts(@Nullable VerbName call, @Nullable ArgumentName name,
                        @Nullable ArgumentPath path, @Nullable List<ArgumentName> arguments) {

        public static Facts of(VerbName call) {
            return new Facts(call, null, null, null);
        }

        /** The facts of a transport refusal, raised before a call is known. */
        public static Facts none() {
            return new Facts(null, null, null, null);
        }

        public Facts naming(ArgumentName argument) {
            return new Facts(call, argument, path, arguments);
        }

        public Facts at(ArgumentPath position) {
            return new Facts(call, name, position, arguments);
        }

        public Facts accepting(List<ArgumentName> declared) {
            return new Facts(call, name, path, List.copyOf(declared));
        }

        @Override
        public VerbName call() {
            return required(call, "call");
        }

        /** The call refused, where the request had become one. */
        public Optional<VerbName> callIfKnown() {
            return Optional.ofNullable(call);
        }

        @Override
        public ArgumentName name() {
            return required(name, "name");
        }

        @Override
        public ArgumentPath path() {
            return required(path, "path");
        }

        @Override
        public List<ArgumentName> arguments() {
            return required(arguments, "arguments");
        }

        private static <T> T required(@Nullable T fact, String what) {
            if (fact == null) {
                throw new IllegalStateException("a refusal text needs the fact " + what
                    + ", and the refusal supplied none");
            }
            return fact;
        }
    }

    /**
     * The texts of one code.
     *
     * @param code    the code on the wire
     * @param steps   the calls the remedy names, in order; listed in
     *                {@code data.next} where the refusal concerns an entry
     *                the caller may see
     * @param repeat  whether the remedy is to make the same call again,
     *                corrected
     * @param reach   where the code can be returned
     * @param message what went wrong, from {@link RefusalMessages}
     * @param remedy  what the caller does next, from {@link RefusalRemedies};
     *                the message ends with it
     * @param further the keys of the further messages {@code message} chooses
     *                from, beside the code's own key, declared with it
     */
    public record Entry(RefusalCode code, List<AssistantVerb> steps, boolean repeat, Reach reach,
                        Function<Facts, String> message, Function<Facts, String> remedy,
                        List<String> further) {

        public Entry {
            steps = List.copyOf(steps);
            further = List.copyOf(further);
        }

        public Entry(RefusalCode code, List<AssistantVerb> steps, boolean repeat, Reach reach,
                     Function<Facts, String> message, Function<Facts, String> remedy) {
            this(code, steps, repeat, reach, message, remedy, List.of());
        }

        /** The key both bundles carry this code's texts under. */
        public String key() {
            return keyOf(code.name());
        }

        /** The whole message: what went wrong, then what to do. */
        public String text(Facts facts) {
            return message.apply(facts) + " " + remedy.apply(facts);
        }

        /** The message as its source writes it, placeholders standing. */
        public String messageTemplate() {
            return Texts.template(MESSAGE_BUNDLE, key());
        }

        /** The remedy as its source writes it, placeholders standing. */
        public String remedyTemplate() {
            return Texts.template(REMEDY_BUNDLE, key());
        }
    }

    /** {@code CONTENT_OVERSIZE} as {@code contentOversize}. */
    public static String keyOf(String code) {
        String[] parts = code.toLowerCase(Locale.ROOT).split("_");
        StringBuilder key = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            key.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return key.toString();
    }

    /**
     * The catalogue.
     *
     * <p>Every remedy is the act to perform, phrased as what to do. A caller
     * that is a model carries out an instruction more reliably than it
     * inverts a prohibition (DEC-0042, DEC-0043 R21).
     */
    private static Map<RefusalCode, Entry> declare() {
        Map<RefusalCode, Entry> declared = new EnumMap<>(RefusalCode.class);
        VerbName read = AssistantVerb.READ.verbName();
        VerbName query = AssistantVerb.QUERY.verbName();
        VerbName digest = AssistantVerb.DIGEST.verbName();
        VerbName update = AssistantVerb.UPDATE.verbName();

        put(declared, RefusalCode.NOT_FOUND, f -> m().notFound(), f -> r().notFound());
        put(declared, RefusalCode.SCOPE_LOCKED, f -> m().scopeLocked(f.call()),
            f -> r().scopeLocked(read, query, digest),
            AssistantVerb.READ, AssistantVerb.QUERY, AssistantVerb.DIGEST);
        put(declared, RefusalCode.SCOPE_READ_ONLY, f -> m().scopeReadOnly(f.call()),
            f -> r().scopeReadOnly(read, query, digest),
            AssistantVerb.READ, AssistantVerb.QUERY, AssistantVerb.DIGEST);
        put(declared, RefusalCode.ROLE_INSUFFICIENT, f -> m().roleInsufficient(f.call()),
            f -> r().roleInsufficient(read, query, digest),
            AssistantVerb.READ, AssistantVerb.QUERY, AssistantVerb.DIGEST);
        // A path below a reserved name is refused before the route is matched
        // (C3.2), and so has no call to name.
        declared.put(RefusalCode.ADDRESS_MALFORMED, new Entry(RefusalCode.ADDRESS_MALFORMED,
            List.of(), true,
            Reach.BOTH, f -> f.callIfKnown().map(m()::addressMalformed)
                .orElseGet(m()::scopeReserved),
            f -> r().addressMalformed(), List.of("scopeReserved")));
        repeat(declared, RefusalCode.KEY_MALFORMED, f -> m().keyMalformed(f.call()),
            f -> r().keyMalformed());
        repeat(declared, RefusalCode.SELECTOR_ABSENT, f -> m().selectorAbsent(f.call()),
            f -> r().selectorAbsent());
        repeat(declared, RefusalCode.SELECTOR_RESERVED, f -> m().selectorReserved(),
            f -> r().selectorReserved());
        repeat(declared, RefusalCode.SELECTOR_MISMATCHED, f -> m().selectorMismatched(f.call()),
            f -> r().selectorMismatched());
        put(declared, RefusalCode.ADDRESS_OCCUPIED, f -> m().addressOccupied(f.call()),
            f -> r().addressOccupied(read, update),
            AssistantVerb.READ, AssistantVerb.UPDATE);
        repeat(declared, RefusalCode.IDEMPOTENCY_KEY_REUSED,
            f -> m().idempotencyKeyReused(f.call()),
            f -> r().idempotencyKeyReused());
        put(declared, RefusalCode.CONFLICT_TOKEN_MISSING, f -> m().conflictTokenMissing(f.call()),
            f -> r().conflictTokenMissing(read), AssistantVerb.READ);
        put(declared, RefusalCode.CONFLICT_TOKEN_STALE, f -> m().conflictTokenStale(f.call()),
            f -> r().conflictTokenStale(read), AssistantVerb.READ);
        repeat(declared, RefusalCode.UPDATE_EMPTY, f -> m().updateEmpty(f.call()),
            f -> r().updateEmpty());
        repeat(declared, RefusalCode.TYPE_UNKNOWN, f -> m().typeUnknown(f.call()),
            f -> r().typeUnknown());
        repeat(declared, RefusalCode.CONTENT_ABSENT, f -> m().contentAbsent(f.call()),
            f -> r().contentAbsent());
        repeat(declared, RefusalCode.CONTENT_OVERSIZE,
            f -> m().contentOversize(Bound.CONTENT_LIMIT),
            f -> r().contentOversize(Bound.CONTENT_LIMIT));
        repeat(declared, RefusalCode.REFERENCE_CREDENTIAL_BEARING,
            f -> m().referenceCredentialBearing(),
            f -> r().referenceCredentialBearing());
        // A tag is named by its argument and never by the token sent.
        repeat(declared, RefusalCode.VALUE_UNDECLARED, f -> m().valueUndeclared(f.call(), f.path()),
            f -> r().valueUndeclared(f.path()));
        repeat(declared, RefusalCode.VALUE_WITHDRAWN, f -> m().valueWithdrawn(f.call(), f.path()),
            f -> r().valueWithdrawn(f.path()));
        repeat(declared, RefusalCode.PAGE_SIZE_REJECTED, f -> m().pageSizeRejected(f.call()),
            f -> r().pageSizeRejected(Bound.PAGE_SIZE_MIN, Bound.PAGE_SIZE_MAX));
        put(declared, RefusalCode.CURSOR_MALFORMED, f -> m().cursorMalformed(query),
            f -> r().cursorMalformed(query), AssistantVerb.QUERY);
        put(declared, RefusalCode.CURSOR_FOREIGN, f -> m().cursorForeign(query),
            f -> r().cursorForeign(query), AssistantVerb.QUERY);
        repeat(declared, RefusalCode.SORT_UNDECLARED, f -> m().sortUndeclared(f.call()),
            f -> r().sortUndeclared());
        put(declared, RefusalCode.ACTOR_UNKNOWN, f -> m().actorUnknown(), f -> r().actorUnknown());
        repeat(declared, RefusalCode.ARGUMENT_UNKNOWN,
            f -> m().argumentUnknown(f.call(), f.arguments()),
            f -> r().argumentUnknown());
        repeat(declared, RefusalCode.ARGUMENT_MISSING, f -> m().argumentMissing(f.call(), f.name()),
            f -> r().argumentMissing(f.name()));
        repeat(declared, RefusalCode.ARGUMENT_INVALID, f -> m().argumentInvalid(f.call(), f.path()),
            f -> r().argumentInvalid(f.path()));
        // A request that fails before it became a call has no call to name.
        declared.put(RefusalCode.UNEXPECTED_FAILURE, new Entry(RefusalCode.UNEXPECTED_FAILURE,
            List.of(), false,
            Reach.BOTH, f -> f.callIfKnown().map(m()::unexpectedFailure)
                .orElseGet(m()::unexpectedFailureOfRequest),
            f -> r().unexpectedFailure(), List.of("unexpectedFailureOfRequest")));

        // --- the generic surface's own -------------------------------------
        // A field fixed for the life of an entry is no argument of any call on
        // the assistant surface, so naming one there is ARGUMENT_UNKNOWN.
        generic(declared, RefusalCode.FIELD_IMMUTABLE, f -> m().fieldImmutable(),
            f -> r().fieldImmutable());
        // The transport reasons are raised before a verb is known, so their
        // texts name none. The surface header is refused before the route is
        // matched, and only the REST surface reads it (C14.4, C14.5).
        generic(declared, RefusalCode.HEADER_INVALID, f -> m().headerInvalid(),
            f -> r().headerInvalid());
        generic(declared, RefusalCode.PAYLOAD_MALFORMED, f -> m().payloadMalformed(),
            f -> r().payloadMalformed());
        generic(declared, RefusalCode.VERB_NOT_CARRIED, f -> m().verbNotCarried(),
            f -> r().verbNotCarried());
        generic(declared, RefusalCode.ADDRESS_TRUNCATED, f -> m().addressTruncated(),
            f -> r().addressTruncated());
        generic(declared, RefusalCode.SESSION_NOT_BOUND, f -> m().sessionNotBound(f.call()),
            f -> r().sessionNotBound());

        return Collections.unmodifiableMap(declared);
    }

    private static RefusalMessages m() {
        return Texts.refusals();
    }

    private static RefusalRemedies r() {
        return Texts.remedies();
    }

    private static void put(Map<RefusalCode, Entry> into, RefusalCode code,
                            Function<Facts, String> message, Function<Facts, String> remedy,
                            AssistantVerb... steps) {
        into.put(code, new Entry(code, List.of(steps), false, Reach.BOTH, message, remedy));
    }

    private static void repeat(Map<RefusalCode, Entry> into, RefusalCode code,
                               Function<Facts, String> message, Function<Facts, String> remedy) {
        into.put(code, new Entry(code, List.of(), true, Reach.BOTH, message, remedy));
    }

    private static void generic(Map<RefusalCode, Entry> into, RefusalCode code,
                                Function<Facts, String> message,
                                Function<Facts, String> remedy) {
        into.put(code, new Entry(code, List.of(), false, Reach.GENERIC, message, remedy));
    }

    // ======================================================================
    // Reading the catalogue
    // ======================================================================

    /** The catalogue as the service carries it, keyed by code. */
    public static Map<RefusalCode, Entry> byCode() {
        return DECLARED;
    }

    /** The declared codes, sorted by code so that the served declaration is stable. */
    public static List<Entry> declared() {
        return DECLARED.values().stream()
            .sorted(Comparator.comparing(entry -> entry.code().name()))
            .toList();
    }

    /** The entry for a code; a code with none is a defect, which the start refuses. */
    public static Entry of(RefusalCode code) {
        Entry entry = DECLARED.get(code);
        if (entry == null) {
            throw new IllegalStateException(code + " is not declared in the refusal catalogue");
        }
        return entry;
    }

    /**
     * Refuses a catalogue that leaves a code undeclared, or declares one whose
     * message or remedy does not build.
     *
     * <p>Every refusal the service raises reaches the caller under a code of
     * {@link RefusalCode}, by the switches there, so a catalogue that words
     * every code words every refusal. Each entry is built once with facts of
     * the declaration's own, so that a text the build accepted and an entry
     * that asks it for a fact it never receives are found here, at start, and
     * not by the first caller refused.
     *
     * @throws IllegalStateException naming every code that is not covered
     */
    public static void requireComplete(Map<RefusalCode, Entry> catalogue) {
        List<RefusalCode> undeclared = Arrays.stream(RefusalCode.values())
            .filter(code -> !catalogue.containsKey(code))
            .toList();
        if (!undeclared.isEmpty()) {
            throw new IllegalStateException(
                "the refusal catalogue does not declare " + undeclared + ". A code the "
                    + "service can answer and the catalogue does not word could only be "
                    + "answered by improvising, so the service does not start.");
        }
        AssistantVerb sample = AssistantVerb.QUERY;
        ArgumentName name = sample.topNames().get(0);
        Facts facts = Facts.of(sample.verbName()).naming(name).at(ArgumentPath.of(name))
            .accepting(sample.topNames());
        for (Entry entry : catalogue.values()) {
            String message;
            String remedy;
            try {
                message = entry.message().apply(facts);
                remedy = entry.remedy().apply(facts);
            } catch (IllegalStateException | TemplateException unbuildable) {
                // A fact the text asks for and the refusal does not supply
                // (Facts), or a template the bundle cannot render.
                throw new IllegalStateException(entry.code() + " is declared with a text "
                    + "that does not build", unbuildable);
            }
            if (message == null || message.isBlank() || remedy == null || remedy.isBlank()) {
                throw new IllegalStateException(
                    entry.code() + " is declared without a message or without a remedy.");
            }
        }
    }

    // ======================================================================
    // Building a message
    // ======================================================================

    /**
     * The message for a code: its message and its remedy, filled with the
     * facts of this refusal and nothing else.
     *
     * @throws IllegalStateException when a text needs a fact the refusal did
     *         not supply
     */
    public static String message(Entry entry, Facts facts) {
        return entry.text(facts);
    }
}
