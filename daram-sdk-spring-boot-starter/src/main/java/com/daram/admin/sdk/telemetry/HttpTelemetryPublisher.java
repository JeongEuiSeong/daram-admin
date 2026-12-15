package com.daram.admin.sdk.telemetry;

import com.daram.admin.sdk.config.AuthRejectionLogger;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.config.TransientFailures;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 로컬/개발 환경용 HTTP 배치 텔레메트리 발행기 (기본값)
 * - 카프카 브로커 설치 없이도 로컬에서 가볍게 동작합니다.
 * - 관리 서버가 재시작·배포 중이라 전송에 실패하면(연결 실패, 5xx, 408, 429) 묶음을 버리지 않고
 *   대기열 앞에 되돌려 다음 주기에 같은 순서로 다시 보냅니다.
 * - 대기열은 {@code daram.sdk.telemetry-buffer-max}건까지만 보관하고, 넘치면 가장 오래된 기록부터 버립니다.
 * - @PreDestroy 종료 시 남은 기록을 모두 보내되, 서버가 응답하지 않으면 무한 대기하지 않고 포기합니다.
 */
@Component
@ConditionalOnProperty(name = "daram.sdk.telemetry-channel", havingValue = "http", matchIfMissing = true)
@Slf4j
public class HttpTelemetryPublisher implements TelemetryPublisher {

    private static final long DROP_LOG_INTERVAL_NANOS = 60_000_000_000L;
    /** 일시 장애로 보내지 못했음을 나타내는 flushBatch 반환값 */
    private static final int TRANSIENT_FAILURE = -1;

    private final RestClient restClient;
    private final DaramSdkProperties properties;
    private final AuthRejectionLogger authRejectionLogger = new AuthRejectionLogger(log);
    private final ConcurrentLinkedDeque<TelemetryRecord> buffer = new ConcurrentLinkedDeque<>();
    /** ConcurrentLinkedDeque.size() 는 O(n) 이므로 건수를 따로 센다. */
    private final AtomicInteger bufferSize = new AtomicInteger();
    private final AtomicLong droppedSinceLastLog = new AtomicLong();
    private final AtomicLong lastDropLogNanos = new AtomicLong(System.nanoTime() - DROP_LOG_INTERVAL_NANOS);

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
        buffer.addLast(record);
        bufferSize.incrementAndGet();
        trimToLimit();
    }

    /** 현재 대기열에 남아 있는 기록 수 (테스트·모니터링용) */
    public int bufferedCount() {
        return bufferSize.get();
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
     * 애플리케이션 종료(SIGTERM/배포) 감지 시 버퍼에 남아있는 로그를 관리 서버로 모두 전송하고 종료한다.
     * 서버가 응답하지 않으면 종료가 멈추지 않도록 첫 일시 장애에서 포기하고 남은 건수를 경고로 남긴다.
     */
    @Override
    @PreDestroy
    public void flushAndShutdown() {
        int remaining = bufferSize.get();
        if (remaining > 0) {
            log.info("Graceful Shutdown 감지: 잔여 텔레메트리 버퍼 {}건을 관리 서버로 최종 플러시합니다...", remaining);
            int flushedCount = 0;
            while (!buffer.isEmpty()) {
                int sent = flushBatch();
                if (sent == TRANSIENT_FAILURE) {
                    log.warn("Graceful Shutdown: 관리 서버가 응답하지 않아 텔레메트리 {}건을 보내지 못하고 종료합니다.",
                            bufferSize.get());
                    return;
                }
                flushedCount += sent;
            }
            log.info("Graceful Shutdown 완료: 총 {}건의 텔레메트리를 관리 서버로 전송했습니다.", flushedCount);
        }
    }

    /**
     * @return 처리(전송 또는 영구 실패로 폐기)한 건수, 일시 장애로 대기열에 되돌렸으면 {@link #TRANSIENT_FAILURE}
     */
    private int flushBatch() {
        if (buffer.isEmpty()) return 0;

        List<TelemetryRecord> batch = new ArrayList<>();
        TelemetryRecord item;
        // 크기 검사를 poll 보다 먼저 해야 한다. 순서가 반대면 배치가 꽉 찬 시점에 꺼낸 1건이 어디에도 담기지 않고 사라진다.
        // 잘못된 설정(0 이하)이어도 1건씩은 보내 버퍼가 비워지도록 한다(종료 플러시 무한 루프·전량 유실 방지).
        int max = Math.max(1, properties.getTelemetryBatchSize());
        while (batch.size() < max && (item = buffer.pollFirst()) != null) {
            bufferSize.decrementAndGet();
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
        } catch (Exception e) {
            if (TransientFailures.isTransient(e)) {
                // 서버 재시작·배포 중: 버리지 않고 원래 순서대로 대기열 앞에 되돌린다.
                requeueFirst(batch);
                log.debug("Telemetry HTTP ingestion deferred ({}건 재대기): {}", batch.size(), e.getMessage());
                return TRANSIENT_FAILURE;
            }
            // 인증/인가 거부(401/403): 재시도해도 동일하게 거부되므로 폐기. 1분 1회로 로그를 제한하고 폐기 건수를 누적한다.
            if (!authRejectionLogger.report("telemetry-ingest", e, batch.size())) {
                // 그 밖의 4xx 등 요청 자체가 잘못된 경우: 다시 보내도 같으므로 폐기한다.
                log.warn("Telemetry HTTP ingestion rejected, {}건 폐기: {}", batch.size(), e.getMessage());
            }
            return batch.size();
        }
    }

    private void requeueFirst(List<TelemetryRecord> batch) {
        for (int i = batch.size() - 1; i >= 0; i--) {
            buffer.addFirst(batch.get(i));
            bufferSize.incrementAndGet();
        }
        trimToLimit();
    }

    /** 상한을 넘으면 가장 오래된 기록부터 버리고, 버린 건수를 1분에 한 번 경고로 남긴다. */
    private void trimToLimit() {
        int limit = Math.max(1, properties.getTelemetryBufferMax());
        while (bufferSize.get() > limit) {
            if (buffer.pollFirst() == null) {
                break;
            }
            bufferSize.decrementAndGet();
            droppedSinceLastLog.incrementAndGet();
        }
        long now = System.nanoTime();
        long last = lastDropLogNanos.get();
        if (droppedSinceLastLog.get() > 0 && now - last >= DROP_LOG_INTERVAL_NANOS
                && lastDropLogNanos.compareAndSet(last, now)) {
            log.warn("텔레메트리 대기열이 가득 차(상한 {}건) 오래된 기록 {}건을 버렸습니다. 관리 서버 연결을 확인하세요.",
                    limit, droppedSinceLastLog.getAndSet(0));
        }
    }
}
