package com.daram.admin.management.sdkauth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** 키 없는 SDK 요청 관측 테이블(sdk_keyless_requests)에서 마지막 관측 후 7일이 지난 행을 매일 삭제한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class SdkKeylessRetentionScheduler {

    static final Duration RETENTION = Duration.ofDays(7);

    private final SdkKeylessRequestRepository repository;
    private final Clock clock;

    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    public int cleanupStaleKeylessRequests() {
        Instant cutoff = Instant.now(clock).minus(RETENTION);
        int deleted = repository.deleteByLastSeenAtBefore(cutoff);
        if (deleted > 0) {
            log.info("Deleted {} keyless request rows not seen since {}", deleted, cutoff);
        }
        return deleted;
    }
}
