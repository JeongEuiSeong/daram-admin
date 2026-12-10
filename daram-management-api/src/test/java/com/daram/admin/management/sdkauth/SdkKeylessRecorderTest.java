package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.mockito.AdditionalAnswers;
import org.mockito.Mockito;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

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
    @Autowired private PlatformTransactionManager txManager;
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
        recorder = new SdkKeylessRecorder(repository, clock, txManager);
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

    @Test
    void insertRaceInsideCallerTransactionDoesNotPoisonItAndStillBumps() {
        repository.saveAndFlush(SdkKeylessRequestEntity.builder()
                .projectKey("sample-service").envType(EnvironmentType.DEV).instanceId("race").pathGroup("snapshot")
                .firstSeenAt(T0).lastSeenAt(T0).hitCount(1L).build());
        // 첫 조회만 "없음"으로 속여 중복 삽입 경합(DataIntegrityViolation)을 재현한다.
        SdkKeylessRequestRepository racing = Mockito.mock(SdkKeylessRequestRepository.class,
                AdditionalAnswers.delegatesTo(repository));
        AtomicInteger calls = new AtomicInteger();
        Mockito.doAnswer(inv -> calls.getAndIncrement() == 0
                        ? Optional.empty()
                        : repository.findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                                inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)))
                .when(racing).findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                        Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());
        Clock clock = Clock.fixed(T0.plusSeconds(5), ZoneOffset.UTC);
        SdkKeylessRecorder racer = new SdkKeylessRecorder(racing, clock, txManager);

        new TransactionTemplate(txManager).executeWithoutResult(
                s -> racer.record("sample-service", EnvironmentType.DEV, "race", "snapshot")); // 커밋 시 예외가 없어야 한다

        assertThat(calls.get()).isEqualTo(2);
        var row = repository.findByProjectKeyAndEnvTypeAndInstanceIdAndPathGroup(
                "sample-service", EnvironmentType.DEV, "race", "snapshot").orElseThrow();
        assertThat(row.getHitCount()).isEqualTo(2);
    }
}
