/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.platform;

import ai.kumbuka.memory.domain.Access;
import ai.kumbuka.memory.domain.MemoryException;
import ai.kumbuka.memory.domain.ScopeAccess;
import ai.kumbuka.memory.tenancy.SubstrateDatabaseResource;
import ai.kumbuka.memory.tenancy.TenantContext;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Resolving a scope against the platform's read contract — and, more
 * importantly, what happens when it cannot be resolved.
 *
 * <p>The interesting assertions here are the refusals. Under row-level
 * security an unbound session and an inaccessible scope produce the same
 * observable thing: zero rows. If the service returned an empty result for
 * both, the next person to see it would read "no such scope", and the
 * plausible repairs for that are to widen a privilege or to keep a local copy
 * of the directory — repairs to a symptom whose cause was a forgotten
 * binding, and each one a hole in the boundary the product sells.
 *
 * <p>So the two cases carry different typed reasons, and neither is ever an
 * empty return.
 */
@QuarkusTest
@QuarkusTestResource(value = SubstrateDatabaseResource.class, restrictToAnnotatedClass = true)
class ScopeDirectoryIT {

    @Inject ScopeDirectory directory;
    @Inject TenantContext tenantContext;

    /**
     * The platform's grant, issued once the service's role exists. In a
     * deployment this is the platform's own migration; here it is a fixture,
     * for the same reason and in the same order.
     */
    @BeforeAll
    static void grantDirectoryAccess() {
        PlatformFixture.grantDirectoryAccess();
    }

    @Test
    void a_scope_the_subject_may_enter_resolves() {
        var access = directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ);

        assertThat(access.slug()).isEqualTo(SubstrateDatabaseResource.PROBE_SCOPE_SLUG);
        assertThat(access.scopeId())
            .isEqualTo(UUID.fromString(SubstrateDatabaseResource.SCOPE_ID));
        assertThat(access.archived())
            .as("archived is published rather than filtered, so a write into a retired "
                + "scope can be refused with a specific error instead of 'not found'")
            .isFalse();
    }

    @Test
    void a_scope_the_subject_may_not_enter_is_a_refusal_and_not_an_empty_result() {
        assertThatThrownBy(() -> directory.resolve("a-subject-who-is-not-a-member",
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ))
            .isInstanceOfSatisfying(MemoryException.class, e -> assertThat(e.reason())
                .as("the directory answers for the bound subject only, and existence in "
                    + "its answer IS the permission — so a subject who is not a member "
                    + "gets a refusal, never an empty list to be worked around")
                .isEqualTo(MemoryException.Reason.SCOPE_UNRESOLVED));
    }

    @Test
    void a_scope_that_does_not_exist_is_a_refusal_too() {
        assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
            "no-such-scope", Access.READ))
            .isInstanceOfSatisfying(MemoryException.class, e ->
                assertThat(e.reason()).isEqualTo(MemoryException.Reason.SCOPE_UNRESOLVED));
    }

    /**
     * The fail-closed probe, both halves.
     *
     * <p>Resolving with no subject must fail with a reason that names the
     * binding — not with the same reason as an inaccessible scope, and not
     * with an empty result. Then the same call with the subject bound must
     * succeed, which is what shows the refusal was about the binding and not
     * about the scope.
     */
    @Test
    void resolving_without_a_bound_session_fails_loudly_and_names_the_binding() {
        assertThatThrownBy(() -> directory.resolve(null,
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ))
            .isInstanceOfSatisfying(MemoryException.class, e -> {
                assertThat(e.reason())
                    .as("an unbound session is a DIFFERENT refusal from an inaccessible "
                        + "scope. Collapsing them is what makes somebody widen a privilege "
                        + "to fix a forgotten set_config")
                    .isEqualTo(MemoryException.Reason.SESSION_NOT_BOUND);
                assertThat(e.getCause())
                    .as("the binding is named in a note for the operator, the cause, and "
                        + "never in a text for the caller")
                    .hasMessageContaining("app.subject");
            });

        assertThatThrownBy(() -> directory.resolve("  ",
            SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ))
            .isInstanceOfSatisfying(MemoryException.class, e ->
                assertThat(e.reason()).isEqualTo(MemoryException.Reason.SESSION_NOT_BOUND));

        // The other half: with the subject bound the same scope resolves. Without
        // this, the assertions above would hold just as well against a directory
        // that never resolves anything at all.
        assertThat(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ).slug())
            .as("and with the session bound the very same call succeeds, which is what "
                + "makes the refusals above about the binding rather than about the view")
            .isEqualTo(SubstrateDatabaseResource.PROBE_SCOPE_SLUG);
    }

    /**
     * The tenant axis reaches the directory too: a subject that is a member
     * under one tenant does not resolve the scope while another tenant is
     * bound. The view keys on both settings, and this is the half that would
     * be missed by only ever testing the subject.
     */
    @Test
    void a_foreign_tenant_binding_does_not_resolve_the_scope() throws Exception {
        try (AutoCloseable ignored = tenantContext.bind(UUID.randomUUID())) {
            assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ))
                .isInstanceOfSatisfying(MemoryException.class, e -> assertThat(e.reason())
                    .as("the directory keys on tenant AND subject; a valid subject under "
                        + "the wrong tenant must not reach the scope")
                    .isEqualTo(MemoryException.Reason.SCOPE_UNRESOLVED));
        }
    }

    // ------------------------------------------------------------------
    // What V24 added: the kind, the lock, and the write right.
    //
    // Measured against the core's own chain on 2026-09-21 before any of this
    // was built, and restated here as expectations taken from that
    // measurement and from the contract — never from what this service
    // happens to answer.
    // ------------------------------------------------------------------

    @Test
    void all_three_scope_kinds_are_answered_and_not_only_the_project_one() {
        assertThat(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG, Access.READ).isPrivate())
            .as("the V21 view filtered to kind = 'project', so a private scope could not "
                + "be addressed at all. V24 removed that filter and this service serves "
                + "all three kinds — a private scope is the container its own content "
                + "lives in")
            .isTrue();

        assertThat(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.GLOBAL_SCOPE_SLUG, Access.READ).kind())
            .isEqualTo(ScopeAccess.KIND_GLOBAL);
    }

    @Test
    void the_private_scope_is_one_container_per_tenant_and_not_one_per_author() {
        assertThat(directory.resolve(SubstrateDatabaseResource.SECOND_SUBJECT,
                SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG, Access.READ).scopeId())
            .as("a second member of the same tenant reaches the SAME private scope. "
                + "Privacy sits one level down, on the entry's owner — which is why the "
                + "same address means different data for two callers, deliberately")
            .isEqualTo(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG, Access.READ).scopeId());
    }

    @Test
    void a_locked_scope_reads_and_refuses_the_write_as_locked() {
        assertThat(directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
                SubstrateDatabaseResource.LOCKED_SCOPE_SLUG, Access.READ).locked())
            .as("reading a locked scope is unaffected; the lock is about writing")
            .isTrue();

        assertThatThrownBy(() -> directory.resolve(SubstrateDatabaseResource.PROBE_SUBJECT,
            SubstrateDatabaseResource.LOCKED_SCOPE_SLUG, Access.WRITE))
            .isInstanceOfSatisfying(MemoryException.class, e -> assertThat(e.reason())
                .as("the lock is an object rule of the scope, and the directory keeps it: "
                    + "a caller the permission check admitted to the write is refused by "
                    + "the lock")
                .isEqualTo(MemoryException.Reason.SCOPE_LOCKED));
    }

    /**
     * The write right the view publishes decides nothing: whether a call may
     * write is the permission its method declares. Before the permission
     * check the directory refused the muted member's write as read-only; it
     * now resolves it, and the view still publishes the write right as it is.
     */
    @Test
    void a_muted_member_is_resolved_for_a_write_while_the_view_still_publishes_no_write_right() {
        assertThat(directory.resolve(SubstrateDatabaseResource.MUTED_SUBJECT,
                SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.READ).canWrite())
            .as("a muted member keeps the scope, and the view publishes no write right for "
                + "it, unchanged")
            .isFalse();

        assertThat(directory.resolve(SubstrateDatabaseResource.MUTED_SUBJECT,
                SubstrateDatabaseResource.PROBE_SCOPE_SLUG, Access.WRITE).slug())
            .as("and the directory resolves the write all the same: can_write is no "
                + "second permission check")
            .isEqualTo(SubstrateDatabaseResource.PROBE_SCOPE_SLUG);

        assertThat(directory.resolve(SubstrateDatabaseResource.MUTED_SUBJECT,
                SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG, Access.WRITE).canWrite())
            .as("and the mute does not reach the member's own private scope, which is "
                + "what MemberWritePolicy says and what the view's derivation carries")
            .isTrue();
    }

    /**
     * The scope set of a call's facts: every scope of the view under the
     * subject's binding, of every kind, and for a subject that is a member of
     * none, nothing -- an answer, not a refusal.
     */
    @Test
    void the_visible_scopes_are_the_subject_s_and_none_for_a_stranger() {
        assertThat(directory.visibleScopes(SubstrateDatabaseResource.PROBE_SUBJECT).stream()
                .map(ScopeAccess::slug).toList())
            .as("the four scopes the substrate stages for the tenant under test, and not "
                + "the other tenant's")
            .containsExactlyInAnyOrder(SubstrateDatabaseResource.PROBE_SCOPE_SLUG,
                SubstrateDatabaseResource.LOCKED_SCOPE_SLUG,
                SubstrateDatabaseResource.PRIVATE_SCOPE_SLUG,
                SubstrateDatabaseResource.GLOBAL_SCOPE_SLUG);

        assertThat(directory.visibleScopes("a-subject-who-is-not-a-member"))
            .as("a subject of no scope may address none")
            .isEmpty();
    }
}
