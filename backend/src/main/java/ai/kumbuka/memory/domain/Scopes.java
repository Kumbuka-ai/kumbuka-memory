/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The scopes a caller may enter, as the domain asks for them.
 *
 * <p>Declared here and answered by {@code platform.ScopeDirectory}, the
 * outbound adapter to the platform's read contract: the domain names what it
 * needs and depends on no package beside {@code repository} (C2.2), while the
 * directory, which reads through the repository and refuses with the domain's
 * reasons, depends on the domain.
 */
public interface Scopes {

    /**
     * The scope a caller named, or a typed refusal: {@code SCOPE_UNRESOLVED}
     * where this subject may not enter it, {@code SCOPE_LOCKED} for a write
     * into a locked scope, {@code SESSION_NOT_BOUND} where the read contract's
     * settings could not be bound.
     *
     * @param subject the calling subject, as derived from the token
     * @param slug    the scope name the caller used
     * @param access  what the call is about to do in that scope
     */
    ScopeAccess resolve(String subject, String slug, Access access);

    /**
     * The scope a stored row belongs to, or empty when this caller may not
     * see it: reached from the technical address, where a refusal would say
     * that the entry exists.
     */
    Optional<ScopeAccess> visibleScopeOf(String subject, UUID scopeId);

    /** The tenant's global scopes this caller can see: none, one, or more. */
    List<ScopeAccess> globalScopes(String subject);
}
