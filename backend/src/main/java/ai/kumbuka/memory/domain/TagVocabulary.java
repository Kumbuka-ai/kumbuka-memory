/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The tags of a scope's vocabulary, as the domain asks for them.
 *
 * <p>Declared here and answered by {@code platform.TagDirectory}, which reads
 * the platform's published vocabulary: the domain depends on no package beside
 * {@code repository} (C2.2). Every method is reached in a transaction whose
 * scope was resolved first (C1.3).
 */
public interface TagVocabulary {

    /** The status of a tag that takes no new assignment, as the platform spells it. */
    String STATUS_RETIRED = "withdrawn";

    /** The tag a token names in one scope, of any status, or empty. */
    Optional<Tag> inScope(UUID scopeId, String token);

    /**
     * The token behind each id, as far as this caller may see it. An id whose
     * tag is not visible is absent from the map.
     */
    Map<UUID, String> tokensOf(Collection<UUID> tagIds);

    /**
     * The ids a set of tokens names across a set of scopes, of any status.
     * A token no scope declares names nothing and is no error.
     */
    List<UUID> idsOf(Collection<UUID> scopeIds, Collection<String> tokens);

    /**
     * One tag of a scope's vocabulary.
     *
     * @param status {@code declared}, or {@link #STATUS_RETIRED}
     */
    record Tag(UUID id, String token, String status) {

        /** Whether the platform has withdrawn the tag: it takes no new assignment. */
        public boolean isRetired() {
            return STATUS_RETIRED.equals(status);
        }
    }
}
