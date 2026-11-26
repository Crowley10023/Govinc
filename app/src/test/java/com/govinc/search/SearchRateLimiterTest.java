package com.govinc.search;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SearchRateLimiterTest {

    @Test
    void blocksAfterTheBudgetAndRecoversWhenTheWindowPasses() {
        SearchRateLimiter limiter = new SearchRateLimiter(3, 60);
        long t0 = 1_000_000L;
        assertThat(limiter.tryAcquire("u1", t0)).isTrue();
        assertThat(limiter.tryAcquire("u1", t0 + 10)).isTrue();
        assertThat(limiter.tryAcquire("u1", t0 + 20)).isTrue();
        assertThat(limiter.tryAcquire("u1", t0 + 30)).isFalse();
        assertThat(limiter.tryAcquire("u2", t0 + 30)).as("budget is per key").isTrue();
        assertThat(limiter.tryAcquire("u1", t0 + 61_000)).isTrue();
    }
}
