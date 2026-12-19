/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.adapter.payload;

import ai.kumbuka.memory.domain.EntryView;
import ai.kumbuka.memory.domain.MemoryException;
import ai.kumbuka.memory.domain.NextStep;
import ai.kumbuka.memory.surface.ArgumentName;
import ai.kumbuka.memory.surface.ArgumentPath;
import ai.kumbuka.memory.surface.AssistantVerb;
import ai.kumbuka.memory.surface.AssistantVerb.Names;
import ai.kumbuka.memory.surface.RefusalCatalogue;
import ai.kumbuka.memory.surface.RefusalCode;
import ai.kumbuka.memory.surface.SurfaceDeclaration;
import ai.kumbuka.memory.surface.SurfaceException;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Every refusal of the assistant surface, in the envelope of DEC-0042, and the
 * message of every refusal of the generic one.
 *
 * <h2>What a message is made of</h2>
 *
 * The reason's message and remedy from the bundles the catalogue names, filled
 * with facts of the placeholder types the declaration builds: the call, the
 * argument a refusal concerns, its position, the names the call declares, and
 * the service's bounds. Never a value the caller sent: a refusal is logged and
 * a value can be content (DEC-0042, DEC-0043 R18). A refusal raised in the
 * domain carries no sentence at all, only its reason and the names of the
 * arguments it concerns, and a name is turned into a placeholder only by
 * finding it in the call's declaration.
 *
 * <h2>What {@code data} carries</h2>
 *
 * {@code attempted} on every refusal. On a refusal of a call's arguments also
 * {@code offenders}, naming the arguments or their positions and never their
 * values (DEC-0042, DEC-0043 R19); on a refusal of an undeclared name, or of a
 * value outside a fixed set, {@code accepts}, the names or values declared.
 * Where the refusal concerns an entry this caller may see, also its
 * {@code state} and {@code next}: the calls the remedy names, each kept only
 * if it would succeed for this caller, judged from the same permissions of the
 * caller that decide an answer's {@code next}; except on {@code SCOPE_READ_ONLY},
 * whose row of the shared code table (C8.7) names no member beside
 * {@code attempted}. A stale conflict token additionally
 * carries the entry as this caller's own read would answer it (DEC-0041).
 * {@code NOT_FOUND} carries no {@code data} at all, on this surface as on the
 * generic one, so that its three causes cannot be told apart (C8.4).
 *
 * <h2>Two ways in</h2>
 *
 * The service's own MCP adapter, and the generic surface called with
 * {@code Kumbuka-Surface: assistant} by a hop that publishes these calls as
 * assistant tools. Both build the refusal here, so the two cannot come to
 * word one differently.
 */
public final class AssistantRefusals {

    /**
     * The refusals that carry nothing under {@code data} but {@code attempted},
     * even where they concern an entry this caller may see: their row of the
     * shared code table (C8.7) names no member. A caller whose permissions of
     * this service are read permissions only is told by the message what it
     * may do instead; the entry's state and the calls open on it are the
     * same whatever it tries to write.
     */
    private static final Set<RefusalCode> ATTEMPTED_ALONE = EnumSet.of(RefusalCode.SCOPE_READ_ONLY);

    /** An offender as the domain names it: an argument, or one of its elements. */
    private static final Pattern OFFENDER = Pattern.compile("([a-z_]+)(?:\\[(\\d+)])?");

    private AssistantRefusals() {
    }

    // ======================================================================
    // The three sources of a refusal
    // ======================================================================

    /** A refusal the argument check made. */
    public static Payloads.RefusalPayload of(AssistantVerb verb, SurfaceException e,
                                      Optional<EntryView> seen) {
        RefusalCatalogue.Entry reason = RefusalCatalogue.of(RefusalCode.of(e.reason()));
        RefusalCatalogue.Facts facts = RefusalCatalogue.Facts.of(verb.verbName())
            .accepting(e.accepts());
        facts = e.name().map(facts::naming).orElse(facts);
        facts = e.path().map(facts::at).orElse(facts);
        RefusalDataPayload data = detail(verb, reason, seen);
        if (e.path().isPresent()) {
            data = data.offending(List.of(e.path().get().value()));
        }
        if (e.reason() == SurfaceException.Reason.ARGUMENT_UNKNOWN) {
            data = data.accepting(e.accepts().stream().map(ArgumentName::value).toList());
        }
        return new Payloads.RefusalPayload(reason.code().name(), reason.text(facts), data);
    }

    /**
     * A refusal the service made.
     *
     * @param reason the catalogue entry for its code, already known to be one
     *               this surface can return
     */
    public static Payloads.RefusalPayload of(AssistantVerb verb, MemoryException e,
                                      RefusalCatalogue.Entry reason, Optional<EntryView> seen) {
        if (reason.code() == RefusalCode.NOT_FOUND) {
            return Payloads.RefusalPayload.notFound();
        }
        RefusalDataPayload data = detail(verb, reason, seen);
        if (e.data().get(AssistantVerb.FIELDS) instanceof EntryView current) {
            data = data.current(current.address().canonical(), current.conflictToken(),
                Payloads.EntryFieldsPayload.of(current));
        }
        if (e.data().get(MemoryException.OFFENDERS) instanceof List<?> offenders) {
            data = data.offending(offenders.stream().map(String::valueOf).toList());
        }
        if (e.data().get(MemoryException.ACCEPTS) instanceof List<?> accepts) {
            data = data.accepting(accepts.stream().map(String::valueOf).toList());
        }
        return new Payloads.RefusalPayload(reason.code().name(), messageFor(verb, e, reason), data);
    }

    /**
     * The message of a refusal the service made, on either surface: the
     * reason's message and remedy, filled with facts of the declaration's own.
     *
     * <p>The generic surface answers with this message too. One wording per
     * reason means the two surfaces cannot come to say different things.
     */
    public static String messageFor(AssistantVerb verb, MemoryException e,
                                    RefusalCatalogue.Entry reason) {
        RefusalCatalogue.Facts facts = RefusalCatalogue.Facts.of(verb.verbName());
        if (e.data().get(MemoryException.OFFENDERS) instanceof List<?> offenders
                && !offenders.isEmpty()) {
            Optional<ArgumentPath> path = pathOf(verb, String.valueOf(offenders.get(0)));
            if (path.isPresent()) {
                facts = facts.at(path.get());
            }
        }
        if (e.reason() == MemoryException.Reason.ARGUMENT_UNKNOWN
                && e.data().get(MemoryException.ACCEPTS) instanceof List<?> accepts) {
            facts = facts.accepting(accepts.stream()
                .map(name -> declared(verb, String.valueOf(name)))
                .toList());
        }
        return reason.text(facts);
    }

    /**
     * The message of a refusal of the transport. Raised before a verb is
     * known, so its texts name none.
     */
    public static String messageFor(RefusalCatalogue.Entry reason) {
        return reason.text(RefusalCatalogue.Facts.none());
    }

    /** The one message the not-found class carries, on every surface. */
    public static String notFound() {
        return RefusalCatalogue.of(RefusalCode.NOT_FOUND)
            .text(RefusalCatalogue.Facts.none());
    }

    /**
     * A failure nobody foresaw, already logged under {@code reference}. The
     * reference travels under {@code data.reference}, and the message points
     * at it: a reference is no placeholder a text may take (C8.3).
     */
    public static Payloads.RefusalPayload unexpected(AssistantVerb verb, String reference) {
        return Payloads.RefusalPayload.unexpected(Optional.of(verb), Optional.of(verb.call()),
            reference);
    }

    /**
     * The entry a refusal carries itself, where it carries one: the current
     * state a stale conflict token was written against.
     */
    public static Optional<EntryView> carried(MemoryException e) {
        return e.data().get(AssistantVerb.FIELDS) instanceof EntryView current
            ? Optional.of(current) : Optional.empty();
    }

    /**
     * Whether a refusal says of itself that there is no entry this caller may
     * see: the not-found class, and a caller with no subject to read as.
     */
    public static boolean concernsNoEntry(MemoryException e) {
        // A spent idempotency key carries nothing beyond the call (C8.7):
        // the entry its first call laid down is the key's business, not this
        // call's, and naming it would tell the caller of a reused key about it.
        return RefusalCode.of(e.reason()) == RefusalCode.NOT_FOUND
            || e.reason() == MemoryException.Reason.ACTOR_UNKNOWN
            || e.reason() == MemoryException.Reason.IDEMPOTENCY_KEY_REUSED;
    }

    // ======================================================================
    // The envelope
    // ======================================================================

    /**
     * The detail every refusal of a call starts from: the call, and where the
     * refusal concerns an entry this caller may see, its state and the calls
     * the remedy names that are open on it.
     */
    private static RefusalDataPayload detail(AssistantVerb verb, RefusalCatalogue.Entry reason,
                                             Optional<EntryView> seen) {
        RefusalDataPayload data = RefusalDataPayload.attempting(verb.call());
        if (ATTEMPTED_ALONE.contains(reason.code())) {
            return data;
        }
        return seen.map(entry -> data.seeing(entry.state(),
                Payloads.NextPayload.of(remedyOn(verb, reason, entry))))
            .orElse(data);
    }

    /** The calls the remedy names that this caller can make on this entry. */
    private static List<NextStep> remedyOn(AssistantVerb attempted,
                                           RefusalCatalogue.Entry reason, EntryView entry) {
        List<AssistantVerb> named = new ArrayList<>(reason.steps());
        if (reason.repeat()) {
            named.add(attempted);
        }
        return named.stream()
            .filter(verb -> SurfaceDeclaration.openOn(verb, entry))
            .map(SurfaceDeclaration::step)
            .toList();
    }

    // ======================================================================
    // From the domain's names to the declaration's
    // ======================================================================

    /**
     * The position an offender names, built from the call's declaration; empty
     * where the call declares no argument by that name. The domain spells an
     * offender as the argument's name, or as the name and an element's
     * position; neither half is ever a value the caller sent.
     */
    private static Optional<ArgumentPath> pathOf(AssistantVerb verb, String offender) {
        Matcher spelled = OFFENDER.matcher(offender);
        if (!spelled.matches()) {
            return Optional.empty();
        }
        return verb.declaredName(spelled.group(1)).map(name -> spelled.group(2) == null
            ? ArgumentPath.of(name)
            : ArgumentPath.at(name, Integer.parseInt(spelled.group(2))));
    }

    /** A name the call declares, as the declaration holds it; any other is a defect. */
    private static ArgumentName declared(AssistantVerb verb, String spelled) {
        return verb.declaredName(spelled).orElseThrow(() -> new IllegalStateException(
            "the domain lists a name " + verb.call() + " does not declare"));
    }

    public static boolean takesAddress(AssistantVerb verb) {
        return verb.topArguments().stream().anyMatch(a -> Names.ADDRESS.equals(a.name()));
    }
}
