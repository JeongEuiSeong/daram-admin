package com.daram.admin.sdk.batch;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.*;
import com.daram.admin.sdk.config.AuthRejectionLogger;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.config.TransientFailures;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Management API (/api/v1/sync/batch/**)와 통신하는 SDK 배치 클라이언트
 *
 * <p>실행 결과 보고는 관리 서버가 재시작·배포 중이라 실패해도(연결 실패, 5xx, 408, 429) 버리지 않는다.
 * 실행마다 최신 상태 1건만 재전송 대기열에 두고, 배치 동기화 주기마다 등록 순서대로 다시 보낸다.
 * 보고에는 그 시점의 전체 상태(건수·상태·시각)가 담기므로 최신 1건만 보내도 서버 상태가 맞춰진다.
 * 종료 보고(COMPLETED/FAILED 등)는 이후의 진행 중 보고로 덮어쓰지 않는다.</p>
 */
@Slf4j
public class DaramBatchClient {

    private final RestClient restClient;
    private final DaramSdkProperties properties;
    private final AuthRejectionLogger authRejectionLogger = new AuthRejectionLogger(log);
    /** executionId → 재전송 대기 중인 최신 보고. 삽입 순서 = 재전송 순서. pendingLock 으로 보호한다. */
    private final LinkedHashMap<String, BatchExecutionReportRequest> pendingReports = new LinkedHashMap<>();
    private final Object pendingLock = new Object();

    private enum SendResult { SENT, DROPPED, DEFERRED }

    public DaramBatchClient(DaramSdkProperties properties) {
        this(properties, new DaramRestClientFactory());
    }

    @Autowired
    public DaramBatchClient(DaramSdkProperties properties, DaramRestClientFactory restClientFactory) {
        this.properties = properties;
        this.restClient = restClientFactory.create(properties);
    }

    public void registerHandlers(String instanceId, List<String> jobKeys) {
        try {
            BatchWorkerRegisterRequest req = BatchWorkerRegisterRequest.builder()
                    .instanceId(instanceId)
                    .projectKey(properties.getProjectKey())
                    .envType(properties.getEnvType())
                    .jobKeys(jobKeys)
                    .build();
            restClient.post()
                    .uri("/api/v1/sync/batch/register")
                    .body(req)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            authRejectionLogger.report("batch/register", e);
            log.debug("[Daram Batch] Failed to register handlers: {}", e.getMessage());
        }
    }

    public List<BatchConfigSyncDto> fetchBatchConfigs() {
        try {
            List<BatchConfigSyncDto> list = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/v1/sync/batch/configs")
                            .queryParam("projectKey", properties.getProjectKey())
                            .queryParam("envType", properties.getEnvType())
                            .build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return list != null ? list : Collections.emptyList();
        } catch (Exception e) {
            authRejectionLogger.report("batch/configs", e);
            log.debug("[Daram Batch] Failed to fetch batch configs: {}", e.getMessage());
            return null; // null은 통신 실패를 의미 (로컬 캐시 유지)
        }
    }

    public List<BatchCommandDto> claimCommands(String instanceId, List<String> jobKeys) {
        if (jobKeys == null || jobKeys.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            Map<String, Object> body = Map.of(
                    "instanceId", instanceId,
                    "projectKey", properties.getProjectKey(),
                    "envType", properties.getEnvType().name(),
                    "jobKeys", jobKeys
            );
            List<BatchCommandDto> list = restClient.post()
                    .uri("/api/v1/sync/batch/commands/claim")
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return list != null ? list : Collections.emptyList();
        } catch (Exception e) {
            authRejectionLogger.report("batch/commands/claim", e);
            log.debug("[Daram Batch] Failed to claim commands: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public void reportExecution(BatchExecutionReportRequest report) {
        if (report == null) {
            return;
        }
        String executionId = report.getExecutionId();
        if (executionId != null) {
            synchronized (pendingLock) {
                BatchExecutionReportRequest queued = pendingReports.get(executionId);
                if (queued != null && isTerminal(queued) && !isTerminal(report)) {
                    // 종료 보고가 아직 전달 대기 중이면 그 뒤의 진행 중 보고는 의미가 없다.
                    return;
                }
                // 새 보고가 최신 상태를 모두 담고 있으므로 이전 대기 건은 대체된다.
                pendingReports.remove(executionId);
            }
        }
        if (send(report, true) == SendResult.DEFERRED && executionId != null) {
            enqueue(report);
        }
    }

    /** 재전송 대기 중인 실행 결과 보고를 등록 순서대로 다시 보낸다. 한 건이라도 일시 장애면 이번 주기는 멈춘다. */
    @Scheduled(fixedDelayString = "${daram.sdk.batch.sync-interval-ms:5000}")
    public void retryPendingReports() {
        List<BatchExecutionReportRequest> snapshot;
        synchronized (pendingLock) {
            if (pendingReports.isEmpty()) {
                return;
            }
            snapshot = new ArrayList<>(pendingReports.values());
        }
        int delivered = 0;
        for (BatchExecutionReportRequest report : snapshot) {
            if (send(report, false) == SendResult.DEFERRED) {
                break;
            }
            synchronized (pendingLock) {
                // 그사이 더 새로운 보고로 대체됐다면 그것은 남겨 둔다.
                if (pendingReports.get(report.getExecutionId()) == report) {
                    pendingReports.remove(report.getExecutionId());
                }
            }
            delivered++;
        }
        if (delivered > 0) {
            log.info("[Daram Batch] Resent {} pending execution report(s), {} still pending",
                    delivered, pendingReportCount());
        }
    }

    /** 재전송 대기 중인 실행 결과 보고 수 (테스트·모니터링용) */
    public int pendingReportCount() {
        synchronized (pendingLock) {
            return pendingReports.size();
        }
    }

    @PreDestroy
    public void flushPendingReports() {
        if (pendingReportCount() == 0) {
            return;
        }
        retryPendingReports();
        int left = pendingReportCount();
        if (left > 0) {
            log.warn("[Daram Batch] 관리 서버가 응답하지 않아 실행 결과 보고 {}건을 보내지 못하고 종료합니다.", left);
        }
    }

    private SendResult send(BatchExecutionReportRequest report, boolean firstAttempt) {
        try {
            restClient.post()
                    .uri("/api/v1/sync/batch/executions/report")
                    .body(report)
                    .retrieve()
                    .toBodilessEntity();
            return SendResult.SENT;
        } catch (Exception e) {
            if (TransientFailures.isTransient(e)) {
                if (firstAttempt) {
                    log.warn("[Daram Batch] Failed to report execution status ({}), will retry: {}",
                            report.getExecutionId(), e.getMessage());
                } else {
                    log.debug("[Daram Batch] Retry of execution report ({}) failed: {}",
                            report.getExecutionId(), e.getMessage());
                }
                return SendResult.DEFERRED;
            }
            authRejectionLogger.report("batch/executions/report", e);
            log.warn("[Daram Batch] Execution report rejected, not retrying ({}): {}",
                    report.getExecutionId(), e.getMessage());
            return SendResult.DROPPED;
        }
    }

    private void enqueue(BatchExecutionReportRequest report) {
        synchronized (pendingLock) {
            String executionId = report.getExecutionId();
            BatchExecutionReportRequest queued = pendingReports.get(executionId);
            if (queued != null && isTerminal(queued) && !isTerminal(report)) {
                return;
            }
            pendingReports.remove(executionId);
            pendingReports.put(executionId, report);

            int limit = Math.max(1, properties.getBatch().getPendingReportMax());
            while (pendingReports.size() > limit) {
                String evicted = evictionCandidate();
                BatchExecutionReportRequest dropped = pendingReports.remove(evicted);
                log.warn("[Daram Batch] 재전송 대기열이 가득 차(상한 {}건) 실행 {}의 {} 보고를 버렸습니다.",
                        limit, evicted, dropped != null ? dropped.getStatus() : null);
            }
        }
    }

    /** 가장 오래된 진행 중 보고, 없으면 가장 오래된 보고. pendingLock 안에서만 호출한다. */
    private String evictionCandidate() {
        Iterator<BatchExecutionReportRequest> it = pendingReports.values().iterator();
        while (it.hasNext()) {
            BatchExecutionReportRequest r = it.next();
            if (!isTerminal(r)) {
                return r.getExecutionId();
            }
        }
        return pendingReports.keySet().iterator().next();
    }

    private static boolean isTerminal(BatchExecutionReportRequest report) {
        return report.getStatus() != null && report.getStatus() != BatchExecutionStatus.RUNNING;
    }

    public BatchLockResponse tryAcquireLock(String lockKey, String instanceId, long ttlSeconds) {
        try {
            BatchLockRequest req = BatchLockRequest.builder()
                    .lockKey(lockKey)
                    .instanceId(instanceId)
                    .ttlSeconds(ttlSeconds)
                    .build();
            BatchLockResponse resp = restClient.post()
                    .uri("/api/v1/sync/batch/locks/acquire")
                    .body(req)
                    .retrieve()
                    .body(BatchLockResponse.class);
            return resp != null ? resp : BatchLockResponse.builder().acquired(false).lockKey(lockKey).build();
        } catch (Exception e) {
            authRejectionLogger.report("batch/locks/acquire", e);
            log.warn("[Daram Batch] Lock acquire request failed for lockKey={}: {}", lockKey, e.getMessage());
            return BatchLockResponse.builder().acquired(false).lockKey(lockKey).ownerInstanceId("UNREACHABLE").build();
        }
    }

    public void releaseLock(String lockKey, String instanceId) {
        try {
            BatchLockRequest req = BatchLockRequest.builder()
                    .lockKey(lockKey)
                    .instanceId(instanceId)
                    .ttlSeconds(0L)
                    .build();
            restClient.post()
                    .uri("/api/v1/sync/batch/locks/release")
                    .body(req)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            authRejectionLogger.report("batch/locks/release", e);
            log.debug("[Daram Batch] Failed to release lock {}: {}", lockKey, e.getMessage());
        }
    }
}
