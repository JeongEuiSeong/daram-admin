package com.daram.admin.management.service;

import com.daram.admin.management.repository.ApiCallPayloadRepository;
import com.daram.admin.management.repository.ApiCallRecordRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class DataRetentionScheduler {

    private final ApiCallPayloadRepository payloadRepository;
    private final ApiCallRecordRepository recordRepository;

    /**
     * PRD 11.5:
     * - Request/Response Body 상세 데이터: 7일 보관 후 자동 삭제
     * - API 호출 통계 및 개별 호출 이력: 90일 보관
     * 매일 새벽 3시에 자동 실행됩니다.
     */
    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void cleanupExpiredTelemetryData() {
        log.info("Starting telemetry data retention cleanup job...");

        // 7일 지난 페이로드 삭제
        Instant payloadCutoff = Instant.now().minus(7, ChronoUnit.DAYS);
        payloadRepository.deleteByCreatedAtBefore(payloadCutoff);
        log.info("Deleted payloads older than {}", payloadCutoff);

        // 90일 지난 호출 기록 삭제
        Instant recordCutoff = Instant.now().minus(90, ChronoUnit.DAYS);
        var oldRecords = recordRepository.findByCreatedAtBefore(recordCutoff);
        if (!oldRecords.isEmpty()) {
            recordRepository.deleteAllInBatch(oldRecords);
            log.info("Deleted {} records older than {}", oldRecords.size(), recordCutoff);
        }

        log.info("Telemetry data retention cleanup completed.");
    }
}
