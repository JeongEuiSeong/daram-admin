package com.daram.admin.management.mcpkey;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * 키마다 고정된 시간 창 안의 횟수를 세는 메모리 카운터. 창은 첫 집계 시각에 시작한다.
 * 항목 수는 maxEntries를 넘지 않는다. 가득 차면 끝난 창을 청소하고, 그래도 자리가 없으면 새 항목은
 * 세지 않고 허용한다. 이 카운터는 인증이 아니라 남용 완화 수단이라, 거부 쪽으로 두면 공격자가 표를 채워
 * 정상 키까지 막을 수 있기 때문이다. 이미 집계 중인 항목의 차단은 가득 차도 유지된다.
 */
final class FixedWindowCounter {

    /** 가득 찬 상태에서 요청마다 전체를 훑지 않도록 청소 간격을 둔다. */
    private static final Duration SWEEP_INTERVAL = Duration.ofSeconds(1);

    private record Window(Instant endsAt, int count) {
    }

    private final int limit;
    private final Duration window;
    private final int maxEntries;
    private final Clock clock;
    private final Map<String, Window> windows = new HashMap<>();
    private Instant nextSweepAt = Instant.MIN;

    FixedWindowCounter(int limit, Duration window, int maxEntries, Clock clock) {
        this.limit = limit;
        this.window = window;
        this.maxEntries = maxEntries;
        this.clock = clock;
    }

    /** 세지 않고 한도를 이미 다 썼는지만 본다. */
    synchronized boolean isExhausted(String key) {
        Window w = windows.get(key);
        return w != null && clock.instant().isBefore(w.endsAt()) && w.count() >= limit;
    }

    /** 한도 안이면 1회를 세고 true, 한도를 다 썼으면 false. */
    synchronized boolean tryAcquire(String key) {
        Instant now = clock.instant();
        Window w = windows.get(key);
        if (w != null && now.isBefore(w.endsAt())) {
            if (w.count() >= limit) {
                return false;
            }
            windows.put(key, new Window(w.endsAt(), w.count() + 1));
            return true;
        }
        if (limit <= 0) {
            return false;
        }
        if (w != null || hasRoom(now)) {
            windows.put(key, new Window(now.plus(window), 1));
        }
        return true;
    }

    private boolean hasRoom(Instant now) {
        if (windows.size() >= maxEntries && !now.isBefore(nextSweepAt)) {
            nextSweepAt = now.plus(SWEEP_INTERVAL);
            windows.values().removeIf(w -> !now.isBefore(w.endsAt()));
        }
        return windows.size() < maxEntries;
    }

    synchronized int size() {
        return windows.size();
    }
}
