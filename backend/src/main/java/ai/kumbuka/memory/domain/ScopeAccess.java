/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

import java.util.UUID;

/**
 * One scope as the platform's read contract answers for it: the access
 * answer, never the membership behind it.
 *
 * <p>{@code archived} is published rather than filtered, deliberately: a
 * write into a retired scope must be refusable with a specific error rather
 * than with "not found", and a directory that hid archived scopes could not
 * tell the two apart. No verb of this service refuses on it yet.
 *
 * <p>{@code canWrite} is published by the view and carried here so that what
 * the platform publishes stays observable; no decision of this service reads
 * it.
 */
public record ScopeAccess(UUID scopeId, UUID tenantId, String slug, boolean archived,
                          String kind, boolean locked, boolean canWrite) {

    /** The kind whose entries are private to their author, as the platform spells it. */
    public static final String KIND_PRIVATE = "private";

    /** The tenant-wide kind, as the platform spells it. */
    public static final String KIND_GLOBAL = "global";

    /** Whether entries in this scope are private to their author. */
    public boolean isPrivate() {
        return KIND_PRIVATE.equals(kind);
    }
}
