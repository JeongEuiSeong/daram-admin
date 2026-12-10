package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SdkKeylessRetentionSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-10T03:30:00Z");

    @Autowired private SdkKeylessRequestRepository repository;
    @Autowired private org.springframework.transaction.PlatformTransactionManager txManager;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    private void seed(String instance, Instant lastSeen) {
        repository.saveAndFlush(SdkKeylessRequestEntity.builder()
                .projectKey("sample-service").envType(EnvironmentType.DEV).instanceId(instance).pathGroup("snapshot")
                .firstSeenAt(lastSeen).lastSeenAt(lastSeen).hitCount(1L).build());
    }

    @Test
    void deletesOnlyRowsNotSeenForMoreThanSevenDays() {
        seed("old", NOW.minus(Duration.ofDays(7)).minusSeconds(1));
        seed("boundary", NOW.minus(Duration.ofDays(7)));
        seed("fresh", NOW.minus(Duration.ofDays(1)));
        SdkKeylessRetentionScheduler scheduler =
                new SdkKeylessRetentionScheduler(repository, Clock.fixed(NOW, ZoneOffset.UTC));

        // 직접 생성한 인스턴스는 @Transactional 프록시를 거치지 않으므로 트랜잭션을 직접 연다.
        int deleted = new org.springframework.transaction.support.TransactionTemplate(txManager)
                .execute(st -> scheduler.cleanupStaleKeylessRequests());

        assertThat(deleted).isEqualTo(1);
        assertThat(repository.findAll()).extracting(SdkKeylessRequestEntity::getInstanceId)
                .containsExactlyInAnyOrder("boundary", "fresh");
    }
}
