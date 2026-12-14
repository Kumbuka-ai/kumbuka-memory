/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.repository;

import ai.kumbuka.memory.domain.PageCursor;
import ai.kumbuka.memory.domain.PageRequest;
import ai.kumbuka.memory.domain.SortKey;

import java.util.Map;

/**
 * The keyset clause of a listing (C9.3): its order, the predicate that
 * continues it after a cursor, and how many rows a page fetches.
 *
 * <p>Keyset, never offset: the page continues after the cursor's sort values,
 * so an entry laid down or withdrawn between two pages moves no other entry
 * from one page to the next. The key is the last sort key in every order,
 * which makes the order total and the continuation exact.
 *
 * <p>Written over the entity alias {@code m} of {@code Memory}, the one
 * object this service lists.
 */
public final class KeysetClause {

    private KeysetClause() {
    }

    /** The order of a listing, the key always last so that no two rows tie. */
    public static String orderBy(SortKey sort, SortKey.Direction direction) {
        String way = direction == SortKey.Direction.ASC ? " ASC" : " DESC";
        return switch (sort) {
            case ID -> "m.key" + way;
            case CREATED_AT -> "m.createdAt" + way + ", m.key" + way;
        };
    }

    /**
     * The rows strictly after the cursor's position, in the listing's order.
     *
     * <p>A row comparison and not the disjunction it is equivalent to. The
     * planner seeks an index to a row comparison over its trailing columns
     * and starts the walk at the cursor; the disjunction it can only apply as
     * a filter, so every page walked from the first row of the listing and
     * discarded everything before the cursor (measured in PageListingPlanIT).
     */
    public static String after(SortKey sort, SortKey.Direction direction) {
        String beyond = direction == SortKey.Direction.ASC ? " > " : " < ";
        return switch (sort) {
            case ID -> "m.key" + beyond + ":afterKey";
            case CREATED_AT -> "(m.createdAt, m.key)" + beyond + "(:afterAt, :afterKey)";
        };
    }

    /** Binds the cursor's sort values the predicate of {@link #after} names. */
    public static void bindAfter(Map<String, Object> bound, SortKey sort, PageCursor cursor) {
        bound.put("afterKey", cursor.key());
        if (sort == SortKey.CREATED_AT) {
            bound.put("afterAt", cursor.createdAt());
        }
    }

    /**
     * The rows a page fetches: one beyond the page, so that "there is more" is
     * known without a second statement. The row is dropped before the page is
     * returned.
     */
    public static int fetched(PageRequest page) {
        return page.pageSize() + 1;
    }
}
