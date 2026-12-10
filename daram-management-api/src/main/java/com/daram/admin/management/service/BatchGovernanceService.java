package com.daram.admin.management.service;

import com.daram.admin.common.enums.*;
import com.daram.admin.common.model.*;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.BatchJobEntity;
import com.daram.admin.management.domain.BatchJobExecutionEntity;
import com.daram.admin.management.domain.BatchTriggerCommandEntity;
import com.daram.admin.management.dto.BatchDto;
import com.daram.admin.management.repository.BatchDistributedLockRepository;
import com.daram.admin.management.repository.BatchJobExecutionRepository;
import com.daram.admin.management.repository.BatchJobRepository;
import com.daram.admin.management.repository.BatchTriggerCommandRepository;
import com.daram.admin.management.sdkauth.SdkScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class BatchGovernanceService {

    private final BatchJobRepository jobRepository;
    private final BatchTriggerCommandRepository commandRepository;
    private final BatchJobExecutionRepository executionRepository;
    private final BatchDistributedLockRepository lockRepository;
    private final AuditLogService auditLogService;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private static final com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Long>> METRICS_TYPE =
            new com.fasterxml.jackson.core.type.TypeReference<>() {};

    private static final long WORKER_ALIVE_THRESHOLD_SECONDS = 45L;
    /** 마지막 하트비트 이후 이 시간 동안 신호가 없고 락도 없으면 Worker Lost 로 판정 */
    static final Duration WORKER_LOST_TIMEOUT = Duration.ofMinutes(10);
    static final String WORKER_LOST_PREFIX = "Worker Lost";
    public static final String WORKER_LOST_MESSAGE =
            WORKER_LOST_PREFIX + ": 실행 중 워커 하트비트가 끊기고 분산 락이 만료되어 자동 실패 처리되었습니다.";

    /**
     * Admin UI: 프로젝트/환경별 배치 잡 목록 및 최근 실행 상태 조회
     */
    @Transactional(readOnly = true)
    public List<BatchDto.BatchJobResponse> listJobs(String projectKey, EnvironmentType envType) {
        List<BatchJobEntity> entities = jobRepository.findByProjectKeyAndEnvTypeOrderByJobKeyAsc(projectKey, envType);
        Instant now = Instant.now();

        return entities.stream().map(job -> {
            Optional<BatchJobExecutionEntity> lastExecOpt =
                    executionRepository.findTopByProjectKeyAndEnvTypeAndJobKeyOrderByStartedAtDesc(
                            projectKey, envType, job.getJobKey());

            boolean workerAlive = job.isWorkerRegistered() && job.getLastWorkerSeenAt() != null
                    && Duration.between(job.getLastWorkerSeenAt(), now).getSeconds() <= WORKER_ALIVE_THRESHOLD_SECONDS;

            String lockKey = buildLockKey(projectKey, envType, job.getJobKey());
            String lockOwner = lockRepository.findCurrentOwner(lockKey);

            return BatchDto.BatchJobResponse.builder()
                    .id(job.getId())
                    .projectKey(job.getProjectKey())
                    .envType(job.getEnvType())
                    .jobKey(job.getJobKey())
                    .jobName(job.getJobName())
                    .description(job.getDescription())
                    .cronExpression(job.getCronExpression())
                    .enabled(job.isEnabled())
                    .allowConcurrent(job.isAllowConcurrent())
                    .defaultParamsJson(job.getDefaultParamsJson())
                    .configVersion(job.getConfigVersion())
                    .workerRegistered(job.isWorkerRegistered())
                    .workerAlive(workerAlive)
                    .lastWorkerSeenAt(job.getLastWorkerSeenAt())
                    .updatedBy(job.getUpdatedBy())
                    .updatedAt(job.getUpdatedAt())
                    .currentLockOwner(lockOwner)
                    .lastExecution(lastExecOpt.map(this::toExecutionSummary).orElse(null))
                    .build();
        }).toList();
    }

    /**
     * Admin UI: 신규 배치 잡 마스터 등록 (DB Source of Truth)
     */
    @Transactional
    public BatchDto.BatchJobResponse createJob(String projectKey, EnvironmentType envType,
                                              BatchDto.CreateBatchJobRequest request, String operator) {
        if (request.getJobKey() == null || request.getJobKey().isBlank()) {
            throw new IllegalArgumentException("Job Key는 필수입니다.");
        }
        if (request.getJobName() == null || request.getJobName().isBlank()) {
            throw new IllegalArgumentException("배치 이름은 필수입니다.");
        }

        String jobKey = request.getJobKey().trim();
        if (jobRepository.existsByProjectKeyAndEnvTypeAndJobKey(projectKey, envType, jobKey)) {
            throw new IllegalArgumentException("이미 등록된 Job Key입니다: " + jobKey);
        }

        String normalizedCron = normalizeAndValidateCron(request.getCronExpression());

        BatchJobEntity entity = BatchJobEntity.builder()
                .projectKey(projectKey)
                .envType(envType)
                .jobKey(jobKey)
                .jobName(request.getJobName().trim())
                .description(request.getDescription())
                .cronExpression(normalizedCron)
                .enabled(request.getEnabled() != null ? request.getEnabled() : true)
                .allowConcurrent(Boolean.TRUE.equals(request.getAllowConcurrent()))
                .defaultParamsJson(request.getDefaultParamsJson())
                .configVersion(1L)
                .workerRegistered(false)
                .createdBy(operator)
                .updatedBy(operator)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();

        jobRepository.save(entity);

        auditLogService.logWithContext("CREATE_BATCH_JOB", "BatchJob", projectKey + ":" + envType + ":" + jobKey,
                operator, "Created batch job with cron=" + normalizedCron,
                null, null, null, "POST", "/api/v1/batches/" + projectKey + "/" + envType, 200,
                null, String.format("{\"jobName\":\"%s\",\"cron\":\"%s\"}", entity.getJobName(), normalizedCron));

        return listJobs(projectKey, envType).stream()
                .filter(j -> j.getJobKey().equals(jobKey))
                .findFirst()
                .orElseThrow();
    }

    /**
     * Admin UI: 배치 메타정보(이름, 설명, 동적 Cron 표현식 등) 수정
     */
    @Transactional
    public BatchDto.BatchJobResponse updateJob(String projectKey, EnvironmentType envType, String jobKey,
                                              BatchDto.UpdateBatchJobRequest request, String operator) {
        BatchJobEntity entity = jobRepository.findByProjectKeyAndEnvTypeAndJobKey(projectKey, envType, jobKey)
                .orElseThrow(() -> new IllegalArgumentException("배치 잡을 찾을 수 없습니다: " + jobKey));

        if (request.getJobName() == null || request.getJobName().isBlank()) {
            throw new IllegalArgumentException("배치 이름은 필수입니다.");
        }

        String normalizedCron = normalizeAndValidateCron(request.getCronExpression());
        String beforeDiff = String.format("{\"jobName\":\"%s\",\"cron\":\"%s\",\"allowConcurrent\":%s}",
                entity.getJobName(), entity.getCronExpression(), entity.isAllowConcurrent());

        entity.setJobName(request.getJobName().trim());
        entity.setDescription(request.getDescription());
        entity.setCronExpression(normalizedCron);
        if (request.getAllowConcurrent() != null) {
            entity.setAllowConcurrent(request.getAllowConcurrent());
        }
        entity.setDefaultParamsJson(request.getDefaultParamsJson());
        entity.setConfigVersion(entity.getConfigVersion() + 1L);
        entity.setUpdatedBy(operator);
        entity.setUpdatedAt(Instant.now());

        jobRepository.save(entity);

        String afterDiff = String.format("{\"jobName\":\"%s\",\"cron\":\"%s\",\"allowConcurrent\":%s,\"version\":%d}",
                entity.getJobName(), entity.getCronExpression(), entity.isAllowConcurrent(), entity.getConfigVersion());

        auditLogService.logWithContext("UPDATE_BATCH_JOB", "BatchJob", projectKey + ":" + envType + ":" + jobKey,
                operator, "Updated batch job metadata/cron",
                null, null, null, "PUT", "/api/v1/batches/" + projectKey + "/" + envType + "/" + jobKey, 200,
                beforeDiff, afterDiff);

        return listJobs(projectKey, envType).stream()
                .filter(j -> j.getJobKey().equals(jobKey))
                .findFirst()
                .orElseThrow();
    }

    /**
     * Admin UI: 배치 Kill-Switch 토글 (사유 필수 검증 및 감사 로그 기록)
     */
    @Transactional
    public BatchDto.BatchJobResponse toggleJob(String projectKey, EnvironmentType envType, String jobKey, String operator) {
        return toggleJob(projectKey, envType, jobKey, null, operator);
    }

    @Transactional
    public BatchDto.BatchJobResponse toggleJob(String projectKey, EnvironmentType envType, String jobKey,
                                              String reason, String operator) {
        BatchJobEntity entity = jobRepository.findByProjectKeyAndEnvTypeAndJobKey(projectKey, envType, jobKey)
                .orElseThrow(() -> new IllegalArgumentException("배치 잡을 찾을 수 없습니다: " + jobKey));

        boolean prev = entity.isEnabled();
        boolean next = !prev;
        String safeReason = (reason != null) ? reason.trim() : "";

        // ACTIVE -> KILLED (비활성화) 전환 시에는 오클릭 방지 및 금융 감사 추적을 위해 사유 입력 강제
        if (!next && safeReason.isBlank()) {
            throw new IllegalArgumentException("배치 실행 중지(Kill-Switch) 시 중단 사유를 반드시 입력해야 합니다.");
        }
        if (safeReason.isBlank()) {
            safeReason = "Re-enabled by operator";
        }

        entity.setEnabled(next);
        entity.setConfigVersion(entity.getConfigVersion() + 1L);
        entity.setUpdatedBy(operator);
        entity.setUpdatedAt(Instant.now());
        jobRepository.save(entity);

        auditLogService.logWithContext("TOGGLE_BATCH_KILLSWITCH", "BatchJob", projectKey + ":" + envType + ":" + jobKey,
                operator, String.format("Kill-Switch toggled to %s (Reason: %s)", next, safeReason),
                null, null, null, "PATCH", "/api/v1/batches/" + projectKey + "/" + envType + "/" + jobKey + "/toggle", 200,
                "{\"enabled\":" + prev + "}",
                String.format("{\"enabled\":%s,\"reason\":\"%s\"}", next, safeReason.replace("\"", "'")));

        return listJobs(projectKey, envType).stream()
                .filter(j -> j.getJobKey().equals(jobKey))
                .findFirst()
                .orElseThrow();
    }

    /**
     * Admin UI: 배치 잡 마스터 삭제
     */
    @Transactional
    public void deleteJob(String projectKey, EnvironmentType envType, String jobKey, String operator) {
        BatchJobEntity entity = jobRepository.findByProjectKeyAndEnvTypeAndJobKey(projectKey, envType, jobKey)
                .orElseThrow(() -> new IllegalArgumentException("배치 잡을 찾을 수 없습니다: " + jobKey));

        jobRepository.delete(entity);
        auditLogService.logWithContext("DELETE_BATCH_JOB", "BatchJob", projectKey + ":" + envType + ":" + jobKey,
                operator, "Deleted batch job master: " + entity.getJobName(),
                null, null, null, "DELETE", "/api/v1/batches/" + projectKey + "/" + envType + "/" + jobKey, 200,
                "{\"jobKey\":\"" + jobKey + "\"}", null);
    }

    /**
     * Admin UI: 수동 실행 트리거 명령 발행 (Command Queue 적재)
     */
    @Transactional
    public String triggerJob(String projectKey, EnvironmentType envType, String jobKey,
                             BatchDto.TriggerBatchRequest request, String operator) {
        BatchJobEntity entity = jobRepository.findByProjectKeyAndEnvTypeAndJobKey(projectKey, envType, jobKey)
                .orElseThrow(() -> new IllegalArgumentException("배치 잡을 찾을 수 없습니다: " + jobKey));

        if (!entity.isEnabled()) {
            throw new IllegalStateException("비활성(Kill-Switched) 상태의 배치는 수동 실행할 수 없습니다. 먼저 활성화해주세요.");
        }

        String params = (request != null && request.getParamsJson() != null && !request.getParamsJson().isBlank())
                ? request.getParamsJson()
                : entity.getDefaultParamsJson();

        String commandId = "cmd-" + UUID.randomUUID().toString().substring(0, 12);
        BatchTriggerCommandEntity cmd = BatchTriggerCommandEntity.builder()
                .commandId(commandId)
                .projectKey(projectKey)
                .envType(envType)
                .jobKey(jobKey)
                .commandType(BatchCommandType.RUN)
                .paramsJson(params)
                .requestedBy(operator)
                .status(BatchCommandStatus.PENDING)
                .createdAt(Instant.now())
                .build();

        commandRepository.save(cmd);

        String reason = request != null && request.getReason() != null ? request.getReason() : "Manual trigger via Admin UI";
        auditLogService.logWithContext("TRIGGER_BATCH_MANUAL", "BatchJob", projectKey + ":" + envType + ":" + jobKey,
                operator, String.format("CommandId=%s, Reason=%s", commandId, reason),
                null, null, null, "POST", "/api/v1/batches/" + projectKey + "/" + envType + "/" + jobKey + "/trigger", 200,
                null, params);

        return commandId;
    }

    /**
     * Admin UI: 실행 중인 배치 강제 중단 명령 발행
     */
    @Transactional
    public String stopExecution(String projectKey, EnvironmentType envType, String executionId, String operator) {
        // 경로의 projectKey/envType로 범위 한정: 타 프로젝트 실행 ID는 미존재와 동일하게 응답한다.
        BatchJobExecutionEntity exec = executionRepository
                .findByExecutionIdAndProjectKeyAndEnvType(executionId, projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("실행 이력을 찾을 수 없습니다: " + executionId));

        if (exec.getStatus() != BatchExecutionStatus.RUNNING) {
            throw new IllegalStateException("현재 RUNNING 상태인 실행만 중단할 수 있습니다.");
        }

        String commandId = "stop-" + UUID.randomUUID().toString().substring(0, 12);
        BatchTriggerCommandEntity cmd = BatchTriggerCommandEntity.builder()
                .commandId(commandId)
                .projectKey(projectKey)
                .envType(envType)
                .jobKey(exec.getJobKey())
                .commandType(BatchCommandType.STOP)
                .targetExecutionId(executionId)
                .requestedBy(operator)
                .status(BatchCommandStatus.PENDING)
                .createdAt(Instant.now())
                .build();

        commandRepository.save(cmd);

        auditLogService.logWithContext("STOP_BATCH_EXECUTION", "BatchExecution", executionId,
                operator, "Requested graceful stop for job=" + exec.getJobKey(),
                null, null, null, "POST", "/api/v1/batches/" + projectKey + "/" + envType + "/executions/" + executionId + "/stop", 200,
                null, null);

        return commandId;
    }

    /**
     * Admin UI: 실행 이력 조회
     */
    @Transactional(readOnly = true)
    public List<BatchDto.BatchExecutionSummary> listExecutions(String projectKey, EnvironmentType envType, String jobKey, int limit) {
        PageRequest page = PageRequest.of(0, Math.min(Math.max(limit, 1), 100));
        List<BatchJobExecutionEntity> entities = (jobKey != null && !jobKey.isBlank())
                ? executionRepository.findByProjectKeyAndEnvTypeAndJobKeyOrderByStartedAtDesc(projectKey, envType, jobKey, page)
                : executionRepository.findByProjectKeyAndEnvTypeOrderByStartedAtDesc(projectKey, envType, page);
        return entities.stream().map(this::toExecutionSummary).toList();
    }

    /**
     * Admin UI: Cron 표현식 유효성 검증 및 다음 실행 예정 시각 3건 미리보기
     */
    public BatchDto.CronPreviewResponse previewCron(String cron) {
        if (cron == null || cron.isBlank()) {
            return BatchDto.CronPreviewResponse.builder()
                    .valid(true)
                    .message("수동 실행 전용 (정기 스케줄 없음)")
                    .nextExecutionTimes(List.of())
                    .build();
        }
        try {
            CronExpression expr = CronExpression.parse(cron.trim());
            List<String> times = new ArrayList<>();
            ZonedDateTime cursor = ZonedDateTime.now(ZoneId.systemDefault());
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            for (int i = 0; i < 3; i++) {
                ZonedDateTime next = expr.next(cursor);
                if (next == null) break;
                times.add(next.format(fmt));
                cursor = next;
            }
            return BatchDto.CronPreviewResponse.builder()
                    .valid(true)
                    .message("유효한 Spring 6필드 Cron 표현식입니다.")
                    .nextExecutionTimes(times)
                    .build();
        } catch (Exception e) {
            return BatchDto.CronPreviewResponse.builder()
                    .valid(false)
                    .message("잘못된 Cron 표현식: " + e.getMessage() + " (예: 초 분 시 일 월 요일 -> 0 0 2 * * *)")
                    .nextExecutionTimes(List.of())
                    .build();
        }
    }

    // ==================== SDK Worker Synchronization ====================

    /**
     * B안 (엄격한 DB 선등록):
     * 워커가 기동/하트비트 시 보유한 핸들러 jobKey 목록을 보고하면,
     * 이미 DB(batch_jobs)에 등록된 jobKey에 한해서만 workerRegistered/lastWorkerSeenAt을 갱신합니다.
     * DB에 없는 jobKey는 자동 생성하지 않으며, DB의 name/cron/description은 절대 덮어쓰지 않습니다.
     */
    @Transactional
    public void registerWorkerHandlers(BatchWorkerRegisterRequest request) {
        if (request == null || request.getJobKeys() == null) {
            return;
        }
        Instant now = Instant.now();
        for (String jobKey : request.getJobKeys()) {
            Optional<BatchJobEntity> opt = jobRepository.findByProjectKeyAndEnvTypeAndJobKey(
                    request.getProjectKey(), request.getEnvType(), jobKey);
            if (opt.isPresent()) {
                BatchJobEntity entity = opt.get();
                entity.setWorkerRegistered(true);
                entity.setLastWorkerSeenAt(now);
                jobRepository.save(entity);
            } else {
                log.debug("[Batch Worker Register] Ignored unregistered jobKey '{}' from instance '{}' (Strict DB-first policy B)",
                        jobKey, request.getInstanceId());
            }
        }
    }

    /**
     * SDK 워커용: DB에 등록된 최신 배치 잡 설정(name, cron, enabled, configVersion 등) 내려주기
     */
    @Transactional(readOnly = true)
    public List<BatchConfigSyncDto> getBatchConfigsForWorker(String projectKey, EnvironmentType envType) {
        return jobRepository.findByProjectKeyAndEnvTypeOrderByJobKeyAsc(projectKey, envType)
                .stream()
                .map(job -> BatchConfigSyncDto.builder()
                        .projectKey(job.getProjectKey())
                        .envType(job.getEnvType())
                        .jobKey(job.getJobKey())
                        .jobName(job.getJobName())
                        .description(job.getDescription())
                        .cronExpression(job.getCronExpression())
                        .enabled(job.isEnabled())
                        .allowConcurrent(job.isAllowConcurrent())
                        .defaultParamsJson(job.getDefaultParamsJson())
                        .configVersion(job.getConfigVersion())
                        .build())
                .toList();
    }

    /**
     * SDK 워커용: 수동 실행/중단 명령을 원자적으로 선점 (다중 인스턴스 중 단 1대만 획득)
     */
    @Transactional
    public List<BatchCommandDto> claimCommands(BatchDto.ClaimCommandsRequest request) {
        if (request == null || request.getInstanceId() == null || request.getJobKeys() == null || request.getJobKeys().isEmpty()) {
            return List.of();
        }

        List<BatchTriggerCommandEntity> pending = commandRepository
                .findByProjectKeyAndEnvTypeAndStatusOrderByCreatedAtAsc(
                        request.getProjectKey(), request.getEnvType(), BatchCommandStatus.PENDING);

        if (pending.isEmpty()) {
            return List.of();
        }

        Set<String> workerJobKeySet = new HashSet<>(request.getJobKeys());
        List<BatchCommandDto> claimed = new ArrayList<>();
        Instant now = Instant.now();

        for (BatchTriggerCommandEntity cmd : pending) {
            if (!workerJobKeySet.contains(cmd.getJobKey())) {
                continue;
            }

            // STOP 명령인 경우 해당 execution을 실제로 실행 중인 워커 인스턴스만 Claim하도록 제한
            if (cmd.getCommandType() == BatchCommandType.STOP && cmd.getTargetExecutionId() != null) {
                Optional<BatchJobExecutionEntity> execOpt = executionRepository.findByExecutionId(cmd.getTargetExecutionId());
                if (execOpt.isPresent() && execOpt.get().getInstanceId() != null
                        && !execOpt.get().getInstanceId().equals(request.getInstanceId())) {
                    continue;
                }
            }

            int updated = commandRepository.claimCommandAtomically(cmd.getCommandId(), request.getInstanceId(), now);
            if (updated == 1) {
                claimed.add(BatchCommandDto.builder()
                        .commandId(cmd.getCommandId())
                        .jobKey(cmd.getJobKey())
                        .commandType(cmd.getCommandType())
                        .targetExecutionId(cmd.getTargetExecutionId())
                        .paramsJson(cmd.getParamsJson())
                        .requestedBy(cmd.getRequestedBy())
                        .build());
            }
        }
        return claimed;
    }

    /**
     * SDK 워커용: 실행 시작/완료/실패 보고 적재
     */
    @Transactional
    public void reportExecution(BatchExecutionReportRequest report) {
        reportExecution(report, null);
    }

    /**
     * scope 가 키 인증 범위(authenticated)이면 기존 executionId 행과 commandId 명령이 같은 project/env 소유인지 검사하고
     * (다르면 SdkScopeMismatchException → 403), 실행 이력에 clientName 을 기록한다. scope 가 null 이거나 keyless 면 기존 동작이다.
     */
    @Transactional
    public void reportExecution(BatchExecutionReportRequest report, SdkScopeGuard.Scope scope) {
        if (report == null || report.getExecutionId() == null) {
            return;
        }
        boolean scoped = scope != null && scope.authenticated();

        Optional<BatchJobExecutionEntity> existing = executionRepository.findByExecutionId(report.getExecutionId());
        Optional<BatchTriggerCommandEntity> command = report.getCommandId() != null
                && report.getStatus() != BatchExecutionStatus.RUNNING
                ? commandRepository.findByCommandId(report.getCommandId()) : Optional.empty();
        if (scoped) {
            // 수정 전에 모두 검사한다: 다른 프로젝트의 실행 행·명령을 건드리는 보고는 통째로 거부.
            existing.ifPresent(e -> scope.assertOwns(e.getProjectKey(), e.getEnvType()));
            command.ifPresent(c -> scope.assertOwns(c.getProjectKey(), c.getEnvType()));
        }

        BatchJobExecutionEntity entity = existing
                .orElseGet(() -> BatchJobExecutionEntity.builder()
                        .executionId(report.getExecutionId())
                        .projectKey(report.getProjectKey())
                        .envType(report.getEnvType())
                        .jobKey(report.getJobKey())
                        .triggerType(report.getTriggerType() != null ? report.getTriggerType() : BatchTriggerType.SCHEDULED)
                        .triggeredBy(report.getTriggeredBy() != null ? report.getTriggeredBy() : "SCHEDULER")
                        .instanceId(report.getInstanceId())
                        .paramsJson(report.getParamsJson())
                        .startedAt(report.getStartedAt() != null ? report.getStartedAt() : Instant.now())
                        .build());

        boolean heartbeat = report.getStatus() == BatchExecutionStatus.RUNNING;
        if (heartbeat && entity.getId() != null && entity.getStatus() != BatchExecutionStatus.RUNNING) {
            if (!isWorkerLost(entity)) {
                // 정상 종료 보고 뒤 늦게 도착한 하트비트는 무시 (종료 상태를 RUNNING 으로 되돌리지 않음)
                return;
            }
            // Worker Lost 로 오판된 실행에서 하트비트가 도착 = 워커 생존 → RUNNING 으로 복구
            log.info("[Batch Governance] Execution {} revived from Worker Lost by heartbeat", entity.getExecutionId());
            entity.setFinishedAt(null);
        }

        entity.setLastHeartbeatAt(Instant.now());
        entity.setStatus(report.getStatus());
        entity.setProcessedCount(report.getProcessedCount());
        entity.setSuccessCount(report.getSuccessCount());
        entity.setFailCount(report.getFailCount());
        entity.setErrorMessage(report.getErrorMessage());
        if (report.getMetrics() != null && !report.getMetrics().isEmpty()) {
            entity.setMetricsJson(writeMetrics(report.getMetrics()));
        }
        if (report.getFinishedAt() != null) {
            entity.setFinishedAt(report.getFinishedAt());
        }
        if (scoped) {
            entity.setClientName(scope.clientName());
        }
        executionRepository.save(entity);

        command.ifPresent(cmd -> {
            cmd.setStatus(BatchCommandStatus.COMPLETED);
            commandRepository.save(cmd);
        });
    }

    public BatchLockResponse acquireLock(BatchLockRequest request) {
        return lockRepository.tryAcquire(request.getLockKey(), request.getInstanceId(), request.getTtlSeconds());
    }

    public boolean releaseLock(BatchLockRequest request) {
        return lockRepository.release(request.getLockKey(), request.getInstanceId());
    }

    /**
     * 좀비 실행 및 만료 락 주기 정리 (1분마다 실행)
     */
    @Scheduled(fixedDelay = 60000L)
    @Transactional
    public void cleanupExpiredLocksAndStaleCommands() {
        int purgedLocks = lockRepository.purgeExpiredLocks();
        if (purgedLocks > 0) {
            log.info("[Batch Governance] Purged {} expired distributed locks", purgedLocks);
        }

        // 마지막 하트비트 이후 10분 이상 신호가 없고 락도 해제/만료되었다면 워커 비정상 종료(Worker Lost)로 간주해 정리.
        // (시작 시각 기준으로 판정하면 하트비트를 보내며 정상 진행 중인 장시간 실행까지 실패 처리되는 문제가 있었음)
        Instant staleCutoff = Instant.now().minus(WORKER_LOST_TIMEOUT);
        List<BatchJobExecutionEntity> staleRuns = executionRepository.findByStatusAndStartedAtBefore(
                BatchExecutionStatus.RUNNING, staleCutoff);
        for (BatchJobExecutionEntity exec : staleRuns) {
            Instant lastSignal = exec.getLastHeartbeatAt() != null ? exec.getLastHeartbeatAt() : exec.getStartedAt();
            if (lastSignal.isAfter(staleCutoff)) {
                continue;
            }
            String lockKey = buildLockKey(exec.getProjectKey(), exec.getEnvType(), exec.getJobKey());
            if (lockRepository.findCurrentOwner(lockKey) == null) {
                exec.setStatus(BatchExecutionStatus.FAILED);
                exec.setErrorMessage(WORKER_LOST_MESSAGE);
                exec.setFinishedAt(Instant.now());
                executionRepository.save(exec);
            }
        }
    }

    private String normalizeAndValidateCron(String cron) {
        if (cron == null || cron.isBlank()) {
            return null;
        }
        String trimmed = cron.trim();
        try {
            CronExpression.parse(trimmed);
            return trimmed;
        } catch (Exception e) {
            throw new IllegalArgumentException("유효하지 않은 Spring 6필드 Cron 표현식입니다: " + trimmed + " (" + e.getMessage() + ")");
        }
    }

    private static boolean isWorkerLost(BatchJobExecutionEntity entity) {
        return entity.getStatus() == BatchExecutionStatus.FAILED
                && entity.getErrorMessage() != null
                && entity.getErrorMessage().startsWith(WORKER_LOST_PREFIX);
    }

    private String buildLockKey(String projectKey, EnvironmentType envType, String jobKey) {
        return projectKey + ":" + envType.name() + ":" + jobKey;
    }

    private BatchDto.BatchExecutionSummary toExecutionSummary(BatchJobExecutionEntity e) {
        return BatchDto.BatchExecutionSummary.builder()
                .executionId(e.getExecutionId())
                .jobKey(e.getJobKey())
                .triggerType(e.getTriggerType())
                .triggeredBy(e.getTriggeredBy())
                .instanceId(e.getInstanceId())
                .paramsJson(e.getParamsJson())
                .status(e.getStatus())
                .processedCount(e.getProcessedCount())
                .successCount(e.getSuccessCount())
                .failCount(e.getFailCount())
                .errorMessage(e.getErrorMessage())
                .metrics(readMetrics(e.getMetricsJson()))
                .startedAt(e.getStartedAt())
                .finishedAt(e.getFinishedAt())
                .build();
    }

    private String writeMetrics(Map<String, Long> metrics) {
        try {
            return objectMapper.writeValueAsString(new LinkedHashMap<>(metrics));
        } catch (Exception ex) {
            log.warn("[Batch] Failed to serialize execution metrics: {}", ex.getMessage());
            return null;
        }
    }

    private Map<String, Long> readMetrics(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, METRICS_TYPE);
        } catch (Exception ex) {
            log.warn("[Batch] Failed to parse execution metrics: {}", ex.getMessage());
            return null;
        }
    }
}
