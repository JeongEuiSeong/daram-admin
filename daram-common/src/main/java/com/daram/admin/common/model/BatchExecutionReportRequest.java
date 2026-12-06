package com.daram.admin.common.model;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchExecutionReportRequest {
    private String executionId;
    private String commandId;
    private String projectKey;
    private EnvironmentType envType;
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
    /** 잡이 기록한 사용자 지표 (예: "수신 건수" -> 1466). 기록 순서 보존, 미사용 시 null */
    private java.util.Map<String, Long> metrics;
    private Instant startedAt;
    private Instant finishedAt;
}
