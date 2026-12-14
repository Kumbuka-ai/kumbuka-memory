/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

/**
 * What a query of entries answers: the page, and how many entries of the scope
 * no page can show.
 *
 * <p>The page is the platform's {@link Page}, the same in every service. The
 * count beside it is this service's own: an entry whose key carries no
 * selector has no address on the surface, so it cannot be listed, and a
 * listing that dropped it silently would be lying about its own completeness.
 *
 * @param page          the page, in the order the query asked for
 * @param unaddressable how many entries of the scope this surface cannot show
 */
public record EntryListing(Page<EntryView> page, long unaddressable) {
}
