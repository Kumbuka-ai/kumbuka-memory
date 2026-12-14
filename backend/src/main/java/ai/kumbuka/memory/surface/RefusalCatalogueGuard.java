/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import java.util.Map;

/**
 * Refuses to bring the service up on a refusal catalogue it cannot serve
 * (C8.5, DEC-0043 R12): a code of {@link RefusalCode} without a message or a
 * remedy, or with a text that does not build.
 *
 * <p>At start and not at the first refusal: a missing text found by a caller
 * is found in production, by somebody who then gets an improvised answer or
 * none. Found here, it is a container that does not come up, with a log line
 * naming the problem; the exception names the codes.
 *
 * <p>{@code CatalogueStartIT} observes a real start refused by a catalogue
 * with a gap.
 */
@ApplicationScoped
public class RefusalCatalogueGuard {

    void onStart(@Observes StartupEvent event) {
        Map<RefusalCode, RefusalCatalogue.Entry> catalogue = catalogue();
        try {
            RefusalCatalogue.requireComplete(catalogue);
        } catch (IllegalStateException refusal) {
            // The log format prints no exception (C13.1): the line names the
            // problem, and the exception, which names the codes, is thrown on.
            PlatformLog.startRefused(PlatformLog.StartProblem.REASON_CATALOGUE_INCOMPLETE);
            throw refusal;
        }
    }

    /**
     * The catalogue the start is checked against.
     *
     * <p>An instance method only so that a start can be observed refusing an
     * incomplete catalogue ({@code CatalogueStartIT}); the service checks the
     * one it carries.
     */
    protected Map<RefusalCode, RefusalCatalogue.Entry> catalogue() {
        return RefusalCatalogue.byCode();
    }
}
