package com.govinc.search;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SearchQueryTest {

    @Test
    void matchingIgnoresCaseAndAccents() {
        assertThat(SearchQuery.of("cestina").score("Čeština")).isPositive();
        assertThat(SearchQuery.of("ÉCOLE").score("ecole primaire")).isPositive();
        assertThat(SearchQuery.of("xyz").score("Čeština")).isNegative();
    }

    @Test
    void exactBeatsPrefixBeatsWordStartBeatsSubstring() {
        int exact = SearchQuery.of("audit").score("Audit");
        int prefix = SearchQuery.of("audit").score("Audit 2026");
        int wordStart = SearchQuery.of("audit").score("Annual audit");
        int substring = SearchQuery.of("audit").score("Reaudited");
        assertThat(exact).isGreaterThan(prefix);
        assertThat(prefix).isGreaterThan(wordStart);
        assertThat(wordStart).isGreaterThan(substring);
        assertThat(substring).isPositive();
    }

    @Test
    void everyTermMustMatchSomewhereAndSecondaryFieldsCount() {
        SearchQuery query = SearchQuery.of("annual finance");
        assertThat(query.score("Annual audit", "Finance department")).isPositive();
        assertThat(query.score("Annual audit", "HR")).isNegative();
    }

    @Test
    void titleMatchRanksAboveSecondaryFieldMatch() {
        SearchQuery query = SearchQuery.of("finance");
        assertThat(query.score("Finance", "x")).isGreaterThan(query.score("Audit", "Finance"));
    }

    @Test
    void inputIsCleanedAndNeverTreatedAsPattern() {
        assertThat(SearchQuery.of("  a\u0000b \t c  ").raw()).isEqualTo("a b c");
        assertThat(SearchQuery.of("%").score("100% done")).isPositive();
        assertThat(SearchQuery.of("%").score("plain")).isNegative();
        assertThat(SearchQuery.of("_").score("a_b")).isPositive();
        assertThat(SearchQuery.of("_").score("ab")).isNegative();
        assertThat(SearchQuery.of("   ").isEmpty()).isTrue();
    }
}
