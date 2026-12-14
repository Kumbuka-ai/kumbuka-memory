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
import jakarta.enterprise.inject.Alternative;

import java.util.EnumMap;
import java.util.Map;

/**
 * The start check of the refusal catalogue, handed a catalogue that leaves
 * one code out.
 *
 * <p>Enabled only by the test profile that selects it, so that a real start
 * of the application can be observed refusing. Everything else about the
 * start is the service's own.
 */
@Alternative
@ApplicationScoped
public class CatalogueWithAGap extends RefusalCatalogueGuard {

    /** The code the domain is answered with on every create with too long a text. */
    public static final RefusalCode LEFT_OUT = RefusalCode.CONTENT_OVERSIZE;

    @Override
    void onStart(@Observes StartupEvent event) {
        super.onStart(event);
    }

    @Override
    protected Map<RefusalCode, RefusalCatalogue.Entry> catalogue() {
        Map<RefusalCode, RefusalCatalogue.Entry> gap = new EnumMap<>(super.catalogue());
        gap.remove(LEFT_OUT);
        return gap;
    }
}
