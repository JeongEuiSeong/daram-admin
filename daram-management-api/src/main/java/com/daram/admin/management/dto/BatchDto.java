package com.daram.admin.management.dto;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

public class BatchDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CreateBatchJobRequest {
        private String jobKey;
        private String jobName;
        private String description;
        private String cronExpression;
        private Boolean enabled;
        private Boolean allowConcurrent;
        private String defaultParamsJson;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UpdateBatchJobRequest {
        private String jobName;
        private String description;
        private String cronExpression;
        private Boolean allowConcurrent;
        private String defaultParamsJson;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TriggerBatchRequest {
        private String paramsJson;
        private String reason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToggleBatchRequest {
        private String reason;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BatchJobResponse {
        private Long id;
        private String projectKey;
        private EnvironmentType envType;
        private String jobKey;
        private String jobName;
        private String description;
        private String cronExpression;
        private boolean enabled;
        private boolean allowConcurrent;
        private String defaultParamsJson;
        private Long configVersion;
        private boolean workerRegistered;
        private boolean workerAlive;
        private Instant lastWorkerSeenAt;
        private String updatedBy;
        private Instant updatedAt;
        private String currentLockOwner;
        private BatchExecutionSummary lastExecution;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BatchExecutionSummary {
        private String executionId;
        private String jobKey;
        private BatchTriggerType triggerType;
        private String triggeredBy;
        private String instanceId;
        private String paramsJson;
        private BatchExecutionStatus status;
        private long processedCount;
        private long successCount;
        private long failCount;
        private String errorMessage;
        /** 잡이 보고한 업무 지표 (기록 순서 보존). 보고하지 않은 실행은 null */
        private java.util.Map<String, Long> metrics;
        private Instant startedAt;
        private Instant finishedAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CronPreviewResponse {
        private boolean valid;
        private String message;
        private List<String> nextExecutionTimes;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ClaimCommandsRequest {
        private String instanceId;
        private String projectKey;
        private EnvironmentType envType;
        private List<String> jobKeys;
    }
}
