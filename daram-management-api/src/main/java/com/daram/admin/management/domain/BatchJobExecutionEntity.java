package com.daram.admin.management.domain;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "batch_job_executions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatchJobExecutionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "execution_id", nullable = false, unique = true, length = 64)
    private String executionId;

    @Column(name = "project_key", nullable = false, length = 64)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "env_type", nullable = false, length = 32)
    private EnvironmentType envType;

    @Column(name = "job_key", nullable = false, length = 128)
    private String jobKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 32)
    private BatchTriggerType triggerType;

    @Column(name = "triggered_by", nullable = false, length = 64)
    private String triggeredBy;

    @Column(name = "instance_id", length = 128)
    private String instanceId;

    @Column(name = "params_json", columnDefinition = "TEXT")
    private String paramsJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private BatchExecutionStatus status;

    @Column(name = "processed_count", nullable = false)
    @Builder.Default
    private long processedCount = 0L;

    @Column(name = "success_count", nullable = false)
    @Builder.Default
    private long successCount = 0L;

    @Column(name = "fail_count", nullable = false)
    @Builder.Default
    private long failCount = 0L;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    /** 잡이 보고한 업무 지표 JSON (순서 보존 객체, 예: {"수신 건수":1466,"저장 건수":1453}) */
    @Column(name = "metrics_json", columnDefinition = "TEXT")
    private String metricsJson;

    @Column(name = "client_name", length = 48)
    private String clientName;

    @Column(name = "started_at", nullable = false)
    @Builder.Default
    private Instant startedAt = Instant.now();

    @Column(name = "finished_at")
    private Instant finishedAt;

    /** 워커가 마지막으로 보고(시작/진행률 하트비트/종료)한 시각. Worker Lost 판정 기준 */
    @Column(name = "last_heartbeat_at")
    private Instant lastHeartbeatAt;
}
