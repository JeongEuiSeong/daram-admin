package com.daram.admin.management.mcpkey;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class FixedWindowCounterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T00:00:00Z"));

    private FixedWindowCounter counter(int limit, int maxEntries) {
        return new FixedWindowCounter(limit, Duration.ofMinutes(1), maxEntries, clock);
    }

    @Test
    @DisplayName("창 안에서 한도까지만 허용하고, 창이 끝나면 다시 허용한다")
    void allowsUpToLimitThenResets() {
        FixedWindowCounter c = counter(3, 10);
        for (int i = 0; i < 3; i++) {
            assertThat(c.isExhausted("a")).isFalse();
            assertThat(c.tryAcquire("a")).isTrue();
        }
        assertThat(c.isExhausted("a")).isTrue();
        assertThat(c.tryAcquire("a")).isFalse();
        assertThat(c.tryAcquire("b")).isTrue();

        clock.advance(Duration.ofSeconds(59));
        assertThat(c.isExhausted("a")).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(c.isExhausted("a")).isFalse();
        assertThat(c.tryAcquire("a")).isTrue();
    }

    @Test
    @DisplayName("가득 차면 새 항목은 기록 없이 통과하고, 이미 막힌 항목은 계속 막힌다")
    void fullCounterNeverGrowsAndKeepsExistingBlocks() {
        FixedWindowCounter c = counter(1, 2);
        c.tryAcquire("a");
        c.tryAcquire("b");
        for (int i = 0; i < 100; i++) {
            assertThat(c.tryAcquire("new-" + i)).isTrue();
        }
        assertThat(c.size()).isEqualTo(2);
        assertThat(c.isExhausted("new-1")).isFalse();
        assertThat(c.tryAcquire("a")).isFalse();
    }

    @Test
    @DisplayName("창이 끝난 항목은 청소되어 새 항목이 다시 집계된다")
    void expiredEntriesAreSwept() {
        FixedWindowCounter c = counter(1, 2);
        c.tryAcquire("a");
        c.tryAcquire("b");
        clock.advance(Duration.ofMinutes(1));
        assertThat(c.tryAcquire("c")).isTrue();
        assertThat(c.tryAcquire("c")).isFalse();
        assertThat(c.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("동시에 요청해도 정확히 한도만큼만 통과한다")
    void concurrentAcquireIsExact() throws Exception {
        FixedWindowCounter c = counter(60, 10);
        int threads = 8;
        var pool = Executors.newFixedThreadPool(threads);
        var start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            results.add(pool.submit(() -> {
                start.await();
                int ok = 0;
                for (int i = 0; i < 100; i++) {
                    ok += c.tryAcquire("k") ? 1 : 0;
                }
                return ok;
            }));
        }
        int total = 0;
        try {
            start.countDown();
            for (Future<Integer> f : results) {
                total += f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(total).isEqualTo(60);
    }
}
