package com.daram.admin.management.sdkauth;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 키 당 interval 에 1회만 통과시키는 메모리 게이트. 엔트리 수는 hard cap 으로 제한한다.
 * cap 에 도달하면 만료 항목을 청소(최대 SWEEP_INTERVAL 마다 1회)하고, 그래도 가득 차 있으면 새 키는 거부(false)한다.
 */
final class RateGate {

    private static final long SWEEP_INTERVAL_MS = 10_000;

    private final Duration interval;
    private final int maxEntries;
    private final ConcurrentHashMap<String, Instant> last = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepMs = new AtomicLong(Long.MIN_VALUE);

    RateGate(Duration interval, int maxEntries) {
        this.interval = interval;
        this.maxEntries = maxEntries;
    }

    boolean tryAcquire(String key, Instant now) {
        if (last.size() >= maxEntries) {
            sweep(now);
        }
        boolean[] allowed = {false};
        last.compute(key, (k, prev) -> {
            if (prev == null) {
                if (last.size() >= maxEntries) {
                    return null; // 가득 참: 새 키는 기록/통과시키지 않고 증가도 없다.
                }
                allowed[0] = true;
                return now;
            }
            if (!now.isBefore(prev.plus(interval))) {
                allowed[0] = true;
                return now;
            }
            return prev;
        });
        return allowed[0];
    }

    private void sweep(Instant now) {
        long nowMs = now.toEpochMilli();
        long prev = lastSweepMs.get();
        if (prev != Long.MIN_VALUE && nowMs - prev < SWEEP_INTERVAL_MS) {
            return;
        }
        if (!lastSweepMs.compareAndSet(prev, nowMs)) {
            return;
        }
        Instant threshold = now.minus(interval);
        last.entrySet().removeIf(e -> e.getValue().isBefore(threshold));
    }

    int size() {
        return last.size();
    }
}
