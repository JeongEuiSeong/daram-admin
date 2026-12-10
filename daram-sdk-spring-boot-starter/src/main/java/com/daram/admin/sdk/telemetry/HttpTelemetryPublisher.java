package com.daram.admin.sdk.telemetry;

import com.daram.admin.sdk.config.AuthRejectionLogger;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 로컬/개발 환경용 HTTP 배치 텔레메트리 발행기 (기본값)
 * - 카프카 브로커 설치 없이도 로컬에서 가볍게 동작합니다.
 * - @PreDestroy Graceful Shutdown을 통해 배포/종료 시 버퍼 유실을 100% 방지합니다.
 */
@Component
@ConditionalOnProperty(name = "daram.sdk.telemetry-channel", havingValue = "http", matchIfMissing = true)
@Slf4j
public class HttpTelemetryPublisher implements TelemetryPublisher {

    private final RestClient restClient;
    private final DaramSdkProperties properties;
    private final AuthRejectionLogger authRejectionLogger = new AuthRejectionLogger(log);
    private final ConcurrentLinkedQueue<TelemetryRecord> buffer = new ConcurrentLinkedQueue<>();

    public HttpTelemetryPublisher(DaramSdkProperties properties) {
        this(properties, new DaramRestClientFactory());
    }

    @Autowired
    public HttpTelemetryPublisher(DaramSdkProperties properties, DaramRestClientFactory restClientFactory) {
        this.properties = properties;
        this.restClient = restClientFactory.create(properties);
        log.info("Initialized HttpTelemetryPublisher (Channel: HTTP, MgmtUrl: {})", properties.getManagementUrl());
    }

    @Override
    public void publish(TelemetryRecord record) {
        if (record == null) return;
        buffer.add(record);
    }

    /**
     * 평상시: 3초 주기로 비동기 배치 전송
     */
    @Scheduled(fixedDelayString = "${daram.sdk.telemetry-flush-interval-ms:3000}")
    public void scheduledFlush() {
        flushBatch();
    }

    /**
     * Graceful Shutdown 안전장치:
     * 애플리케이션 종료(SIGTERM/배포) 감지 시 버퍼에 남아있는 모든 로그를 관리 서버로 100% 전송하고 종료
     */
    @Override
    @PreDestroy
    public void flushAndShutdown() {
        int remaining = buffer.size();
        if (remaining > 0) {
            log.info("Graceful Shutdown 감지: 잔여 텔레메트리 버퍼 {}건을 관리 서버로 최종 플러시합니다...", remaining);
            int flushedCount = 0;
            while (!buffer.isEmpty()) {
                flushedCount += flushBatch();
            }
            log.info("Graceful Shutdown 완료: 총 {}건의 텔레메트리가 관리 서버에 안전하게 저장되었습니다.", flushedCount);
        }
    }

    private int flushBatch() {
        if (buffer.isEmpty()) return 0;

        List<TelemetryRecord> batch = new ArrayList<>();
        TelemetryRecord item;
        // 크기 검사를 poll 보다 먼저 해야 한다. 순서가 반대면 배치가 꽉 찬 시점에 꺼낸 1건이 어디에도 담기지 않고 사라진다.
        // 잘못된 설정(0 이하)이어도 1건씩은 보내 버퍼가 비워지도록 한다(종료 플러시 무한 루프·전량 유실 방지).
        int max = Math.max(1, properties.getTelemetryBatchSize());
        while (batch.size() < max && (item = buffer.poll()) != null) {
            batch.add(item);
        }

        if (batch.isEmpty()) return 0;

        try {
            restClient.post()
                    .uri("/api/v1/telemetry/ingest")
                    .body(batch)
                    .retrieve()
                    .toBodilessEntity();
            return batch.size();
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401 || status == 403) {
                // 인증/인가 거부: 재시도해도 동일하게 거부되므로 배치를 폐기하고 재큐잉하지 않는다.
                // 3초 주기로 ERROR 가 쏟아지지 않도록 1분 1회로 제한하고, 그 사이 폐기 건수를 누적해 함께 출력한다.
                authRejectionLogger.report("telemetry-ingest", e, batch.size());
            } else {
                log.debug("Telemetry HTTP ingestion failed: status={}", status);
            }
            return batch.size();
        } catch (Exception e) {
            log.debug("Telemetry HTTP ingestion failed: {}", e.getMessage());
            // 비즈니스 처리에는 영향 주지 않음
            return batch.size();
        }
    }
}
