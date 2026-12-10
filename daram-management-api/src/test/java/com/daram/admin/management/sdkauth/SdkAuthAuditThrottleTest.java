package com.daram.admin.management.sdkauth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SdkAuthAuditThrottleTest {

    @Test
    void hardCapRejectsNewSourcesWithoutGrowing() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC);
        SdkAuthAuditThrottle t = new SdkAuthAuditThrottle(clock, 2);
        assertThat(t.shouldAudit("A", "1")).isTrue();
        assertThat(t.shouldAudit("A", "2")).isTrue();
        assertThat(t.shouldAudit("A", "3")).isFalse(); // cap 도달: 새 source 는 기록하지 않는다
        assertThat(t.shouldAudit("A", "3")).isFalse();
        assertThat(t.shouldAudit("A", "1")).isFalse(); // 기존 키는 여전히 1분 제한
    }

    @Test
    void oncePerMinutePerActionAndSource() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-10T00:00:00Z"));
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId z) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        SdkAuthAuditThrottle t = new SdkAuthAuditThrottle(clock);
        assertThat(t.shouldAudit("SDK_AUTH_FAILED", "1.1.1.1")).isTrue();
        assertThat(t.shouldAudit("SDK_AUTH_FAILED", "1.1.1.1")).isFalse();
        assertThat(t.shouldAudit("SDK_AUTH_FAILED", "2.2.2.2")).isTrue();
        assertThat(t.shouldAudit("SDK_SCOPE_MISMATCH", "1.1.1.1")).isTrue();
        now.set(now.get().plus(Duration.ofSeconds(61)));
        assertThat(t.shouldAudit("SDK_AUTH_FAILED", "1.1.1.1")).isTrue();
    }
}
