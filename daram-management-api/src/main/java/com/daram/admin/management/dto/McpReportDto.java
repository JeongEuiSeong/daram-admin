package com.daram.admin.management.dto;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;

import java.time.Instant;
import java.util.List;

/** MCP 조회 API 응답. params/metrics/payload 는 어디에도 담지 않는다. */
public final class McpReportDto {

    private McpReportDto() {
    }

    public record KeyInfo(String prefix, Instant expiresAt, long daysUntilExpiry) {
    }

    public record ProjectItem(String projectKey, String name, List<EnvironmentType> envTypes) {
    }

    public record ProjectsResponse(KeyInfo key, List<ProjectItem> projects) {
    }

    public record JobSummary(String jobKey, String jobName, String cron,
                             long runs, long completed, long failed, long running,
                             BatchExecutionStatus lastStatus, Instant lastStartedAt, Instant lastFinishedAt,
                             String lastError, Double durationMedianSec, Long durationMaxSec,
                             Instant lastWorkerSeenAt, Long runningSinceSec, Instant lastHeartbeatAt) {
    }

    public record SummaryResponse(String projectKey, EnvironmentType envType, Instant from, Instant to,
                                  List<JobSummary> jobs) {
    }

    public record ExecutionItem(String executionId, String jobKey, BatchExecutionStatus status,
                                BatchTriggerType triggerType, String triggeredBy,
                                Instant startedAt, Instant finishedAt, String error) {
    }

    public record ExecutionsResponse(List<ExecutionItem> items, boolean truncated) {
    }
}
