/*
 * Copyright 2026 mourtazaakil
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.mourtazaakil.ladr4j.cli.option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mourtazaakil.ladr4j.core.retrieval.Filter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FilterParserTest {

    @Test
    void producesNoFilterWithoutSpecification() {
        assertThat(FilterParser.parse(List.of())).isEmpty();
    }

    @Test
    void acceptsASingleValueOfAKey() {
        assertThat(FilterParser.parse(List.of("lang=en"))).contains(Filter.equal("lang", "en"));
    }

    @Test
    void keepsAnEqualsSignInsideTheValue() {
        assertThat(FilterParser.parse(List.of("query=a=b"))).contains(Filter.equal("query", "a=b"));
    }

    @Test
    void acceptsAnyOfSeveralValuesOfTheSameKey() {
        assertThat(FilterParser.parse(List.of("lang=en", "lang=fr")))
                .contains(Filter.anyOf("lang", List.of("en", "fr")));
    }

    @Test
    void requiresAllOfTheDifferentKeys() {
        Filter filter =
                FilterParser.parse(List.of("lang=en", "tenant=acme", "lang=fr")).orElseThrow();

        assertThat(filter).isInstanceOf(Filter.AllOf.class);
        assertThat(((Filter.AllOf) filter).filters())
                .containsExactlyInAnyOrder(Filter.anyOf("lang", List.of("en", "fr")), Filter.equal("tenant", "acme"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"lang", "=en", ""})
    void rejectsASpecificationWithoutKeyOrSeparator(String specification) {
        assertThatThrownBy(() -> FilterParser.parse(List.of(specification)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("--filter")
                .hasMessageContaining("'" + specification + "'");
    }
}
