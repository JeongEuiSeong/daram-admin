package com.daram.admin.management.sdkauth;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/** 인증/스코프 실패 감사 로그 폭주 방지: (action, source) 당 1분에 1건만 허용한다. */
@Component
@RequiredArgsConstructor
public class SdkAuthAuditThrottle {

    private static final Duration INTERVAL = Duration.ofMinutes(1);
    private static final int MAX_ENTRIES = 10_000;

    private final Clock clock;
    private final ConcurrentHashMap<String, Instant> last = new ConcurrentHashMap<>();

    public boolean shouldAudit(String action, String sourceKey) {
        Instant now = Instant.now(clock);
        if (last.size() > MAX_ENTRIES) {
            Instant threshold = now.minus(INTERVAL);
            last.entrySet().removeIf(e -> e.getValue().isBefore(threshold));
        }
        boolean[] allowed = {false};
        last.compute(action + "|" + sourceKey, (k, prev) -> {
            if (prev == null || !now.isBefore(prev.plus(INTERVAL))) {
                allowed[0] = true;
                return now;
            }
            return prev;
        });
        return allowed[0];
    }
}
