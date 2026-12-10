package com.daram.admin.sdk.batch;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.*;
import com.daram.admin.sdk.config.AuthRejectionLogger;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Management API (/api/v1/sync/batch/**)와 통신하는 SDK 배치 클라이언트
 */
@Slf4j
public class DaramBatchClient {

    private final RestClient restClient;
    private final DaramSdkProperties properties;
    private final AuthRejectionLogger authRejectionLogger = new AuthRejectionLogger(log);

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
        try {
            restClient.post()
                    .uri("/api/v1/sync/batch/executions/report")
                    .body(report)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            authRejectionLogger.report("batch/executions/report", e);
            log.warn("[Daram Batch] Failed to report execution status ({}): {}", report.getExecutionId(), e.getMessage());
        }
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
