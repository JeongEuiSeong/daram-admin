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
    private Instant startedAt;
    private Instant finishedAt;
}
