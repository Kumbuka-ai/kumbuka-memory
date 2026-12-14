/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.surface;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The start check of the declaration (C5.6), observed refusing, once for each
 * thing it refuses.
 *
 * <p>The checks take the declaration as served and the codes of the catalogue
 * as plain values, so each runs here against a declaration that breaks it,
 * without the service. That the declaration the service carries passes what
 * the check checks is held by {@code SurfaceDeclarationGuardProbe} of the
 * conformance kit, against the declaration the build writes; what stays here
 * is the check's own behaviour, each refusal observed. The refusal catalogue
 * has a start check of its own ({@code RefusalCatalogueTest}).
 */
class DeclarationGuardTest {

    private static final Set<String> CATALOGUE = Set.of("NOT_FOUND", "TYPE_UNKNOWN");

    @Test
    void a_declaration_that_keeps_every_rule_passes() {
        assertThatCode(() -> DeclarationGuard.requireServable(declaration(), CATALOGUE))
            .doesNotThrowAnyException();
    }

    @Test
    void two_calls_under_one_name_refuse_the_start() {
        Map<String, Object> declaration = declaration();
        calls(declaration).add(call("memory_read", "Reads one entry."));
        assertThatThrownBy(() -> DeclarationGuard.requireServable(declaration, CATALOGUE))
            .as("RED STATE, observed: a duplicate call name refuses the start, and names it")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("two calls are declared as memory_read");
    }

    @Test
    void a_call_with_no_description_refuses_the_start() {
        Map<String, Object> blank = declaration();
        calls(blank).get(0).put("description", " ");
        assertThatThrownBy(() -> DeclarationGuard.requireServable(blank, CATALOGUE))
            .as("RED STATE, observed: a blank description refuses the start, naming the call")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read is declared without a description");
        Map<String, Object> absent = declaration();
        calls(absent).get(0).remove("description");
        assertThatThrownBy(() -> DeclarationGuard.requireServable(absent, CATALOGUE))
            .as("RED STATE, observed: so does a description that is not there")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read is declared without a description");
    }

    @Test
    void a_description_over_the_budget_refuses_the_start() {
        Map<String, Object> declaration = declaration();
        calls(declaration).get(0).put("description",
            "x".repeat(SurfaceDeclaration.DESCRIPTION_BUDGET + 1));
        assertThatThrownBy(() -> DeclarationGuard.requireServable(declaration, CATALOGUE))
            .as("RED STATE, observed: a description one character over the budget refuses "
                + "the start, naming the call")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read's description has 501 characters");
        calls(declaration).get(0).put("description",
            "x".repeat(SurfaceDeclaration.DESCRIPTION_BUDGET));
        assertThatCode(() -> DeclarationGuard.requireServable(declaration, CATALOGUE))
            .as("and one at the budget passes").doesNotThrowAnyException();
    }

    @Test
    void a_call_with_no_arguments_or_an_undescribed_one_refuses_the_start() {
        Map<String, Object> none = declaration();
        calls(none).get(0).put("arguments", List.of());
        assertThatThrownBy(() -> DeclarationGuard.requireServable(none, CATALOGUE))
            .as("RED STATE, observed: a call with no arguments refuses the start")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read is declared with no arguments");
        Map<String, Object> undescribed = declaration();
        argument(undescribed).put("description", " ");
        assertThatThrownBy(() -> DeclarationGuard.requireServable(undescribed, CATALOGUE))
            .as("RED STATE, observed: an argument with no description refuses the start, "
                + "naming the argument")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read declares address without a description");
    }

    @Test
    void a_refusal_the_catalogue_does_not_declare_refuses_the_start() {
        Map<String, Object> declaration = declaration();
        calls(declaration).get(0).put("refusals", List.of("NOT_FOUND", "SCOPE_VANISHED"));
        assertThatThrownBy(() -> DeclarationGuard.requireServable(declaration, CATALOGUE))
            .as("RED STATE, observed: a call naming a reason the catalogue lacks refuses "
                + "the start, naming the reason")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read is declared to refuse with [SCOPE_VANISHED]");
    }

    @Test
    void an_argument_with_a_keyword_the_tool_schema_does_not_carry_refuses_the_start() {
        Map<String, List<Argument>> arguments = Map.of(AssistantVerb.READ.call(), List.of(
            Argument.top("address", Argument.STRING, true, ArgumentDescriptions::address,
                Map.of("pattern", "^memory://"))));
        assertThatThrownBy(() -> DeclarationGuard.requireKnownKeywords(arguments))
            .as("RED STATE, observed: a keyword outside the tool schema refuses the start, "
                + "naming call, argument and keyword")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("memory_read declares address with the schema keyword "
                + "pattern");
        assertThatCode(() -> DeclarationGuard.requireKnownKeywords(Map.of(
                AssistantVerb.QUERY.call(), AssistantVerb.QUERY.arguments())))
            .as("the keywords the service declares pass").doesNotThrowAnyException();
    }

    @Test
    void a_declaration_without_its_calls_refuses_the_start() {
        Map<String, Object> declaration = declaration();
        declaration.remove("calls");
        assertThatThrownBy(() -> DeclarationGuard.requireServable(declaration, CATALOGUE))
            .as("RED STATE, observed: a declaration missing a member the checks read is "
                + "refused rather than passed for having nothing to check")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("the declaration is declared without calls");
    }

    /** One call that keeps every rule. */
    private static Map<String, Object> declaration() {
        Map<String, Object> declaration = new LinkedHashMap<>();
        declaration.put("calls", new ArrayList<>(List.of(call("memory_read", "Reads one entry."))));
        return declaration;
    }

    private static Map<String, Object> call(String name, String description) {
        Map<String, Object> argument = new LinkedHashMap<>();
        argument.put("name", "address");
        argument.put("description", "the complete address of the entry");
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("call", name);
        call.put("description", description);
        call.put("arguments", new ArrayList<>(List.of(argument)));
        call.put("refusals", List.of("NOT_FOUND"));
        return call;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> calls(Map<String, Object> declaration) {
        return (List<Map<String, Object>>) declaration.get("calls");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> argument(Map<String, Object> declaration) {
        return ((List<Map<String, Object>>) calls(declaration).get(0).get("arguments")).get(0);
    }
}
