/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import ai.kumbuka.memory.domain.Actor;
import ai.kumbuka.memory.domain.DigestService;
import ai.kumbuka.memory.domain.DigestView;
import ai.kumbuka.memory.domain.Draft;
import ai.kumbuka.memory.domain.EntryAddress;
import ai.kumbuka.memory.domain.EntryView;
import ai.kumbuka.memory.domain.IdempotencyKey;
import ai.kumbuka.memory.domain.Memory;
import ai.kumbuka.memory.domain.MemoryException;
import ai.kumbuka.memory.domain.MemoryService;
import ai.kumbuka.memory.domain.NextStep;
import ai.kumbuka.memory.domain.EntryListing;
import ai.kumbuka.memory.domain.PageCursor;
import ai.kumbuka.memory.domain.PageRequest;
import ai.kumbuka.memory.domain.Patch;
import ai.kumbuka.memory.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The verbs, once, for every protocol that reaches them.
 *
 * <h2>Why this layer exists at all</h2>
 *
 * Two protocols reach it: REST, which the router calls, and MCP, which an
 * assistant calls directly where there is no router in front of the service.
 * Both call these methods and no others, so a verb behaves the same whichever
 * surface it was called through. What the layer also earns is that the
 * address grammar, the predicate vocabulary and the next-step table are not in
 * a resource class, where they would be indistinguishable from the concerns of
 * one protocol and would move with the next change to it.
 *
 * <h2>What belongs here and what does not</h2>
 *
 * Here: which verbs exist, what they take, what a caller may write as an
 * address, which predicates a query carries, and which calls an answer offers
 * next. Not here: whether a particular caller may make one — that is the
 * permission each method of the domain declares, decided by the permission
 * check before the method runs — and nothing about HTTP. The grammar runs
 * here first, before that check: it is decidable without knowing a scope, so
 * a malformed address is answered as such whatever scope it names (C1.3).
 */
@ApplicationScoped
@TenantBound
public class VerbSurface {

    @Inject MemoryService memory;
    @Inject DigestService digests;

    // ======================================================================
    // The verbs
    // ======================================================================

    /**
     * Lays down a new entry in a scope, under a selector.
     *
     * <p>The address is truncated at the selector and the key completes it.
     * The key is a value of the entry — it is what the table stores and what
     * {@code read} answers with — so it arrives with the other values and not
     * as a path segment, and the selector it carries has to be the one the
     * path named.
     */
    @Transactional
    public Answer create(Actor actor, String scope, String selector, NewEntry values) {
        return create(actor, scope, selector, values, IdempotencyKey.NONE);
    }

    /** {@code create}, under the idempotency key the call carried (C10.4). */
    @Transactional
    public Answer create(Actor actor, String scope, String selector, NewEntry values,
                         IdempotencyKey key) {
        // The key's form is argument form, decided before the scope (C1.3):
        // a key a ledger cannot hold is refused, never shortened (C10.4).
        if (!key.wellFormed()) {
            throw SurfaceException.invalid(ArgumentPath.of(AssistantVerb.CREATE
                .declaredName(AssistantVerb.Names.IDEMPOTENCY_KEY)
                .orElseThrow(() -> new IllegalStateException(
                    "create declares no argument " + AssistantVerb.Names.IDEMPOTENCY_KEY))));
        }
        EntryAddress address = AddressParser.ofKey(scope, values.key());
        AddressParser.requireAgreement(selectorOf(selector), address);
        AddressParser.requireWritableSelector(address);

        return answerFor(logged(memory.create(actor, address.scope(), address.key(),
            new Draft(values.type(), values.content(), values.reference(), values.fixed()),
            key), PlatformLog::created));
    }

    /** The entry at a canonical address. */
    @Transactional
    public Answer read(Actor actor, AddressParser.Parts parts) {
        EntryAddress address = AddressParser.parse(parts);
        return answerFor(memory.read(actor, address.scope(), address.key()));
    }

    /**
     * The entry a technical address names.
     *
     * <p>The answer carries the canonical address all the same — the uuid goes
     * in and never comes back out, which is what "no uuid in any answer" means
     * where a uuid is a legitimate thing to send.
     */
    @Transactional
    public Answer readTechnical(Actor actor, UUID logicalId) {
        return answerFor(memory.readByLogicalId(actor, logicalId));
    }

    /** Changes an entry's content, type or reference. */
    @Transactional
    public Answer update(Actor actor, AddressParser.Parts parts, @Nullable String conflictToken,
                         Patch patch) {
        EntryAddress address = AddressParser.parse(parts);
        AddressParser.requireWritableSelector(address);
        return answerFor(logged(memory.update(actor, address.scope(), address.key(),
            conflictToken, patch), PlatformLog::updated));
    }

    /** Takes an entry out of force, by whatever means this edition withdraws. */
    @Transactional
    public MemoryService.Withdrawn withdraw(Actor actor, AddressParser.Parts parts,
                                            @Nullable String conflictToken) {
        EntryAddress address = AddressParser.parse(parts);
        AddressParser.requireWritableSelector(address);
        return logged(memory.withdraw(actor, address.scope(), address.key(), conflictToken),
            PlatformLog::withdrawn);
    }

    /**
     * The answer of a write, after its one INFO line (C13.3): the verb and
     * the entry by its technical address, for a write that wrote something.
     * Written here and not in the domain, which logs nothing (DEC-0051, C4).
     */
    private static <T> T logged(MemoryService.Written<T> written,
                                Consumer<PlatformLog.TechnicalAddress> line) {
        Memory stored = written.stored();
        if (stored != null) {
            line.accept(PlatformLog.TechnicalAddress.of(stored));
        }
        return written.answer();
    }

    /**
     * One page of a scope, optionally narrowed to a selector.
     *
     * @param selector the selector; absent for every selector of the scope
     * @param asked    the narrowing and the page, their form already checked
     *                 by the adapter (C1.2); the type is checked against the
     *                 entry types once the scope is resolved (C1.3)
     */
    @Transactional
    public EntryListing query(Actor actor, String scope, @Nullable String selector, Query asked) {
        AddressParser.refuseReservedScope(scope);
        if (selector != null) {
            // Checked even though nothing is addressed by it: a caller that
            // mistyped a selector would otherwise get an empty page, which
            // reads as "there is nothing of that kind here".
            AddressParser.parse(scope, selector, "x");
        }
        // The cursor's form is decided here, before the scope (C1.3): it is
        // decidable without one, so an unreadable cursor answers
        // CURSOR_MALFORMED on a scope the caller cannot see as on one it can,
        // and says nothing about the scope. Its binding to the scope is
        // decided by MemoryService once the scope is resolved.
        String after = asked.page().after();
        if (after != null) {
            PageCursor.decode(after);
        }
        return memory.query(actor, scope, selector,
            new MemoryService.Narrowing(asked.type(), asked.text(), asked.tag()), asked.page());
    }

    /**
     * Everything in force in a scope, whole, or narrowed to tags.
     *
     * @param types the types to carry, or null for the scope's selection
     * @param tags  the tags to narrow to, or null or empty for none
     */
    @Transactional
    public DigestView digest(Actor actor, String scope, @Nullable List<String> types,
                             @Nullable List<String> tags) {
        AddressParser.refuseReservedScope(scope);
        return digests.digest(actor, scope, types, tags);
    }

    /** Attaches a tag of the scope's vocabulary to the entry at an address. */
    @Transactional
    public Answer tagAttach(Actor actor, AddressParser.Parts parts, String tag) {
        EntryAddress address = AddressParser.parse(parts);
        AddressParser.requireWritableSelector(address);
        return answerFor(logged(memory.tagAttach(actor, address.scope(), address.key(), tag),
            PlatformLog::tagAttached));
    }

    /** Detaches a tag from the entry at an address. */
    @Transactional
    public Answer tagDetach(Actor actor, AddressParser.Parts parts, String tag) {
        EntryAddress address = AddressParser.parse(parts);
        AddressParser.requireWritableSelector(address);
        return answerFor(logged(memory.tagDetach(actor, address.scope(), address.key(), tag),
            PlatformLog::tagDetached));
    }

    // ======================================================================
    // The next steps
    // ======================================================================

    /**
     * The calls this caller may make on this entry, from the state it is in.
     *
     * <p>Computed from the same facts that permit and refuse them, carried on
     * the projection: the permissions the call holds, and whether the
     * entry's scope is locked ({@link SurfaceDeclaration#openOn}). A second
     * table would drift from the one that decides what succeeds, and a listed
     * call that is then refused is exactly what the rule forbids (DEC-0040).
     *
     * <p>{@code read} is here for every caller that holds the read
     * permission, which every role that reads an entry holds, so for them the
     * list is never empty. {@code waiting_for} — the member for an answer with
     * no next step and no finished object — does not arise in this service:
     * an entry waits for nothing and is never in a state that only somebody
     * else can move.
     */
    public static List<NextStep> nextFor(EntryView entry) {
        List<NextStep> next = new ArrayList<>();
        NextStepTexts texts = Texts.next();
        if (SurfaceDeclaration.openOn(AssistantVerb.READ, entry)) {
            next.add(new NextStep(SurfaceDeclaration.restName(AssistantVerb.READ),
                texts.genericRead()));
        }
        if (SurfaceDeclaration.openOn(AssistantVerb.UPDATE, entry)) {
            next.add(new NextStep(SurfaceDeclaration.restName(AssistantVerb.UPDATE),
                texts.genericUpdate()));
        }
        if (SurfaceDeclaration.openOn(AssistantVerb.WITHDRAW, entry)) {
            next.add(new NextStep(SurfaceDeclaration.restName(AssistantVerb.WITHDRAW),
                texts.genericWithdraw()));
        }
        return List.copyOf(next);
    }

    /**
     * The selector as a path segment, refused where it is absent.
     *
     * <p>{@code create} is addressed at a collection, and a collection here
     * always names a selector: an entry has to stand under one.
     */
    private static String selectorOf(String selector) {
        return Optional.ofNullable(selector)
            .filter(s -> !s.isBlank())
            .orElseThrow(() -> new MemoryException(MemoryException.Reason.SELECTOR_ABSENT));
    }

    // ======================================================================
    // What a verb answers
    // ======================================================================

    private static Answer answerFor(EntryView entry) {
        return new Answer(entry, nextFor(entry));
    }

    /**
     * One answer about one entry.
     *
     * <p>The entry and the steps open to this caller, kept apart: the steps
     * are computed per caller and are not values of the entry, so they travel
     * beside it here and beside {@code fields} on the wire.
     */
    public record Answer(EntryView entry, List<NextStep> next) {
    }

    /**
     * The values {@code create} takes.
     *
     * <p>The key is among them and the scope is not. The key is stored on the
     * entry; the scope is where the entry stands and arrives as part of the
     * address.
     *
     * <p>Each value is absent where the caller sent none; the verb refuses the
     * absence of the three it needs, and a reference that is absent is an
     * entry without one.
     */
    public record NewEntry(@Nullable String key, @Nullable String type,
                           @Nullable String content, @Nullable String reference,
                           List<String> fixed) {

        public NewEntry {
            fixed = List.copyOf(fixed);
        }

        /** The values of a create that names no fixed field. */
        public NewEntry(@Nullable String key, @Nullable String type, @Nullable String content,
                        @Nullable String reference) {
            this(key, type, content, reference, List.of());
        }
    }

    /**
     * What {@code query} takes beside its address: the narrowing and the page.
     *
     * @param type the entry type to narrow to, as the caller wrote it; absent
     *             for every type
     * @param text the text to narrow to; absent for any text
     * @param tag  the token of a tag the entries carry; absent for any tags
     * @param page the page asked for
     */
    public record Query(@Nullable String type, @Nullable String text, @Nullable String tag,
                        PageRequest page) {
    }
}
