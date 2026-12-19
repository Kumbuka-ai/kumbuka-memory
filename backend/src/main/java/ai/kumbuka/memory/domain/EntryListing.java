/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

/**
 * What a query of entries answers: the page.
 *
 * <p>The page is the platform's {@link Page}, the same in every service, and
 * a page is exactly its objects and the cursor of the next one (C9.2). An
 * entry whose key carries no selector has no address on the surface and is
 * on no page; the digest of the scope counts it ({@link DigestView}).
 *
 * @param page the page, in the order the query asked for
 */
public record EntryListing(Page<EntryView> page) {
}
