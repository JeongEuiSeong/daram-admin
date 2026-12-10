package com.daram.admin.management.sdkauth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * 인증/스코프 실패 감사 로그(및 경고 로그) 폭주 방지: (action, source) 당 1분에 1건만 허용한다.
 * 추적 키가 hard cap 을 넘으면 새 source 는 false(기록 안 함)를 반환한다.
 */
@Component
public class SdkAuthAuditThrottle {

    static final int MAX_ENTRIES = 10_000;

    private final Clock clock;
    private final RateGate gate;

    @Autowired
    public SdkAuthAuditThrottle(Clock clock) {
        this(clock, MAX_ENTRIES);
    }

    SdkAuthAuditThrottle(Clock clock, int maxEntries) {
        this.clock = clock;
        this.gate = new RateGate(Duration.ofMinutes(1), maxEntries,
                "sdk auth audit throttle saturated; new sources not audited");
    }

    public boolean shouldAudit(String action, String sourceKey) {
        return gate.tryAcquire(action + "|" + sourceKey, Instant.now(clock));
    }
}
