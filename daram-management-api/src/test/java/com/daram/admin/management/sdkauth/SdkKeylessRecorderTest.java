package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SdkKeylessRecorderTest {

    private static final Instant T0 = Instant.parse("2026-12-10T00:00:00Z");

    @Autowired private SdkKeylessRequestRepository repository;
    private final AtomicReference<Instant> now = new AtomicReference<>(T0);
    private SdkKeylessRecorder recorder;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        now.set(T0);
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        recorder = new SdkKeylessRecorder(repository, clock);
    }

    @Test
    void upsertsAndThrottlesToOncePerMinutePerKey() {
        recorder.record("sample-service", EnvironmentType.DEV, "inst-1", "snapshot");
        recorder.record("sample-service", EnvironmentType.DEV, "inst-1", "snapshot"); // 같은 분: 건너뜀
        var row = repository.findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                "sample-service", EnvironmentType.DEV, "inst-1", "snapshot").orElseThrow();
        assertThat(row.getHitCount()).isEqualTo(1);

        now.set(T0.plus(Duration.ofSeconds(61)));
        recorder.record("sample-service", EnvironmentType.DEV, "inst-1", "snapshot");
        row = repository.findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                "sample-service", EnvironmentType.DEV, "inst-1", "snapshot").orElseThrow();
        assertThat(repository.count()).isEqualTo(1);
        assertThat(row.getHitCount()).isEqualTo(2);
        assertThat(row.getLastSeenAt()).isEqualTo(T0.plus(Duration.ofSeconds(61)));
        assertThat(row.getFirstSeenAt()).isEqualTo(T0);
    }

    @Test
    void nullInstanceIdStoredAsEmptyAndDistinctKeysAreSeparate() {
        recorder.record("sample-service", EnvironmentType.DEV, null, "version");
        recorder.record("sample-service", EnvironmentType.DEV, "inst-2", "version");
        assertThat(repository.count()).isEqualTo(2);
        assertThat(repository.findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                "sample-service", EnvironmentType.DEV, "", "version")).isPresent();
    }

    @Test
    void skipsWhenProjectOrEnvUnknown() {
        recorder.record(null, EnvironmentType.DEV, "i", "snapshot");
        recorder.record("  ", EnvironmentType.DEV, "i", "snapshot");
        recorder.record("unknown", EnvironmentType.DEV, "i", "snapshot");
        recorder.record("sample-service", null, "i", "snapshot");
        assertThat(repository.count()).isZero();
    }
}
