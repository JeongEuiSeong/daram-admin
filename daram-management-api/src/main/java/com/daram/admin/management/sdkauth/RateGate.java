package com.daram.admin.management.sdkauth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 키 당 interval 에 1회만 통과시키는 메모리 게이트. 엔트리 수는 hard cap 으로 제한한다.
 * cap 에 도달하면 만료 항목을 청소(최대 SWEEP_INTERVAL 마다 1회)하고, 그래도 가득 차 있으면 새 키는 거부(false)한다.
 */
final class RateGate {

    private static final Logger log = LoggerFactory.getLogger(RateGate.class);
    private static final long SWEEP_INTERVAL_MS = 10_000;
    private static final long SATURATION_WARN_INTERVAL_MS = 60_000;

    private final Duration interval;
    private final int maxEntries;
    private final ConcurrentHashMap<String, Instant> last = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepMs = new AtomicLong(Long.MIN_VALUE);
    private final AtomicLong lastSaturationWarnMs = new AtomicLong(Long.MIN_VALUE);
    private final String saturationMessage;

    RateGate(Duration interval, int maxEntries) {
        this(interval, maxEntries, null);
    }

    /** @param saturationMessage cap 도달로 새 키를 거부할 때 최대 1분에 1회 WARN 으로 남길 메시지(null 이면 로그 없음) */
    RateGate(Duration interval, int maxEntries, String saturationMessage) {
        this.interval = interval;
        this.maxEntries = maxEntries;
        this.saturationMessage = saturationMessage;
    }

    boolean tryAcquire(String key, Instant now) {
        if (last.size() >= maxEntries) {
            sweep(now);
        }
        boolean[] allowed = {false};
        boolean[] saturated = {false};
        last.compute(key, (k, prev) -> {
            if (prev == null) {
                if (last.size() >= maxEntries) {
                    saturated[0] = true;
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
        if (saturated[0]) {
            warnSaturated(now);
        }
        return allowed[0];
    }

    private void warnSaturated(Instant now) {
        if (saturationMessage == null) {
            return;
        }
        long nowMs = now.toEpochMilli();
        long prev = lastSaturationWarnMs.get();
        if ((prev == Long.MIN_VALUE || nowMs - prev >= SATURATION_WARN_INTERVAL_MS)
                && lastSaturationWarnMs.compareAndSet(prev, nowMs)) {
            log.warn(saturationMessage);
        }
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
