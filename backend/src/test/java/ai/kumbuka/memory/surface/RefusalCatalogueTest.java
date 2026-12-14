/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import ai.kumbuka.memory.domain.MemoryException;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The start check of the refusal catalogue (C8.5), observed refusing, once for
 * each thing it refuses.
 *
 * <p>The catalogue's own texts come from the bundles, which exist only in a
 * running application; the check here reads a catalogue whose texts are
 * stubbed. That the start check runs at the start and that every code is
 * declared with a message and a remedy in the declaration the service serves
 * is held by {@code RefusalCatalogueGuardProbe} of the conformance kit; that a
 * real start is refused by {@code CatalogueStartIT}.
 */
class RefusalCatalogueTest {

    @Test
    void the_catalogue_with_stubbed_texts_passes() {
        assertThatCode(() -> RefusalCatalogue.requireComplete(stubbed()))
            .doesNotThrowAnyException();
    }

    @Test
    void a_code_missing_from_the_catalogue_refuses_and_is_named() {
        Map<RefusalCode, RefusalCatalogue.Entry> gap = stubbed();
        gap.remove(RefusalCode.CONTENT_OVERSIZE);
        assertThatThrownBy(() -> RefusalCatalogue.requireComplete(gap))
            .as("RED STATE, observed: a catalogue without a code the domain is answered "
                + "with is refused, naming it")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CONTENT_OVERSIZE");
    }

    @Test
    void the_collapsed_reasons_are_answered_with_the_one_not_found() {
        assertThat(RefusalCode.of(MemoryException.Reason.ENTRY_ABSENT))
            .as("an address with nothing behind it is answered as NOT_FOUND (DEC-0042)")
            .isEqualTo(RefusalCode.NOT_FOUND);
        assertThat(RefusalCode.of(MemoryException.Reason.SCOPE_UNRESOLVED))
            .as("and so is a scope this caller may not enter, so the two cannot be told "
                + "apart")
            .isEqualTo(RefusalCode.NOT_FOUND);
        Map<RefusalCode, RefusalCatalogue.Entry> gap = stubbed();
        gap.remove(RefusalCode.NOT_FOUND);
        assertThatThrownBy(() -> RefusalCatalogue.requireComplete(gap))
            .as("RED STATE, observed: without NOT_FOUND both are undeclared")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("NOT_FOUND");
    }

    @Test
    void a_code_of_grammar_or_transport_is_held_to_the_same_rule() {
        Map<RefusalCode, RefusalCatalogue.Entry> gap = stubbed();
        gap.remove(RefusalCode.ARGUMENT_MISSING);
        assertThatThrownBy(() -> RefusalCatalogue.requireComplete(gap))
            .as("RED STATE, observed: a code of the assistant surface's arguments is "
                + "required as the domain's are")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("ARGUMENT_MISSING");
    }

    @Test
    void a_code_declared_without_a_message_refuses() {
        Map<RefusalCode, RefusalCatalogue.Entry> blank = stubbed();
        blank.put(RefusalCode.TYPE_UNKNOWN, texts(blank.get(RefusalCode.TYPE_UNKNOWN),
            facts -> " ", facts -> "Write one of the types."));
        assertThatThrownBy(() -> RefusalCatalogue.requireComplete(blank))
            .as("RED STATE, observed: a code whose message is blank refuses, naming it")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("TYPE_UNKNOWN is declared without a message");
    }

    @Test
    void a_code_whose_text_needs_a_fact_it_never_receives_refuses() {
        Map<RefusalCode, RefusalCatalogue.Entry> unbuildable = stubbed();
        unbuildable.put(RefusalCode.CONTENT_ABSENT, texts(unbuildable.get(RefusalCode.CONTENT_ABSENT),
            facts -> "The content is missing.",
            facts -> RefusalCatalogue.Facts.none().call().toString()));
        assertThatThrownBy(() -> RefusalCatalogue.requireComplete(unbuildable))
            .as("RED STATE, observed: a text that asks for a fact no refusal supplies is "
                + "found at start, not by the first caller refused")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CONTENT_ABSENT is declared with a text that does not build");
    }

    /** The catalogue the service carries, its texts replaced by text of the test's own. */
    private static Map<RefusalCode, RefusalCatalogue.Entry> stubbed() {
        Map<RefusalCode, RefusalCatalogue.Entry> stubbed = new EnumMap<>(RefusalCode.class);
        RefusalCatalogue.byCode().forEach((code, entry) -> stubbed.put(code,
            texts(entry, facts -> "Something about " + code + ".", facts -> "Do this.")));
        return stubbed;
    }

    private static RefusalCatalogue.Entry texts(RefusalCatalogue.Entry kept,
                                                Function<RefusalCatalogue.Facts, String> message,
                                                Function<RefusalCatalogue.Facts, String> remedy) {
        return new RefusalCatalogue.Entry(kept.code(), kept.steps(), kept.repeat(), kept.reach(),
            message, remedy);
    }
}
