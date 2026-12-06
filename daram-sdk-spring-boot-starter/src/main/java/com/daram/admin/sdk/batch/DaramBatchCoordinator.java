package com.daram.admin.sdk.batch;

import com.daram.admin.common.enums.BatchCommandType;
import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.model.BatchCommandDto;
import com.daram.admin.common.model.BatchConfigSyncDto;
import com.daram.admin.common.model.BatchExecutionReportRequest;
import com.daram.admin.common.model.BatchLockResponse;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.sync.ConfigurationSyncClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.event.EventListener;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Daram SDK 분산 배치 코디네이터
 * - @DaramBatchJob 빈 메서드를 스캔하여 핸들러로 등록합니다.
 * - DB(Control Plane)의 최신 배치 설정(cron, enabled 등)을 주기적으로 동기화하고
 *   재배포 없이 동적으로 Cron 스케줄을 추가/변경/중단(Reschedule)합니다.
 * - 다중 인스턴스 환경에서 중앙 DB 락(/api/v1/sync/batch/locks)을 통해 중복 실행을 원천 차단합니다.
 * - 관리 콘솔의 수동 실행(RUN) / 강제 중단(STOP) 명령을 Pull 방식으로 수신하여 실행합니다.
 * - 실행 중에는 하트비트로 락 TTL 을 연장하고 진행률(RUNNING)을 보고해, 장시간 실행이 Worker Lost 로 오판되지 않게 합니다.
 */
@Slf4j
public class DaramBatchCoordinator implements ApplicationContextAware {

    private final DaramBatchClient batchClient;
    private final DaramSdkProperties properties;
    private final ObjectMapper objectMapper;
    private final String instanceId;

    private ApplicationContext applicationContext;
    private final Map<String, BatchHandler> handlers = new ConcurrentHashMap<>();
    private final Map<String, BatchConfigSyncDto> syncedConfigs = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> scheduledTasks = new ConcurrentHashMap<>();
    private final Map<String, DaramBatchContext> activeContexts = new ConcurrentHashMap<>();
    private final Set<String> heldLocks = ConcurrentHashMap.newKeySet();

    private final ThreadPoolTaskScheduler taskScheduler;
    private final ExecutorService workerExecutor;
    private volatile boolean initialized = false;

    public DaramBatchCoordinator(DaramBatchClient batchClient,
                                 DaramSdkProperties properties,
                                 ObjectMapper objectMapper,
                                 ConfigurationSyncClient syncClient) {
        this.batchClient = batchClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.instanceId = syncClient != null ? syncClient.getInstanceId() : "batch-" + UUID.randomUUID().toString().substring(0, 8);

        this.taskScheduler = new ThreadPoolTaskScheduler();
        this.taskScheduler.setPoolSize(4);
        this.taskScheduler.setThreadNamePrefix("daram-batch-sched-");
        this.taskScheduler.initialize();

        AtomicInteger threadSeq = new AtomicInteger(1);
        this.workerExecutor = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r);
            t.setName("daram-batch-worker-" + threadSeq.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        scanBatchHandlers();
        initialized = true;
        if (!handlers.isEmpty()) {
            log.info("[Daram Batch] Discovered {} @DaramBatchJob handler(s): {}", handlers.size(), handlers.keySet());
            syncAndReschedule();
        }
    }

    void scanBatchHandlers() {
        if (applicationContext == null) return;
        String[] beanNames = applicationContext.getBeanDefinitionNames();
        for (String beanName : beanNames) {
            Object bean;
            try {
                bean = applicationContext.getBean(beanName);
            } catch (Exception e) {
                continue;
            }
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            Map<Method, DaramBatchJob> annotatedMethods = MethodIntrospector.selectMethods(
                    targetClass,
                    (MethodIntrospector.MetadataLookup<DaramBatchJob>) method ->
                            AnnotatedElementUtils.findMergedAnnotation(method, DaramBatchJob.class)
            );
            for (Map.Entry<Method, DaramBatchJob> entry : annotatedMethods.entrySet()) {
                Method method = entry.getKey();
                DaramBatchJob ann = entry.getValue();
                String jobKey = !ann.key().isBlank() ? ann.key().trim() : ann.value().trim();
                if (jobKey.isBlank()) {
                    throw new IllegalStateException("@DaramBatchJob requires a non-blank key on method: " + method);
                }
                Class<?>[] paramTypes = method.getParameterTypes();
                boolean acceptsContext = paramTypes.length == 1 && DaramBatchContext.class.isAssignableFrom(paramTypes[0]);
                if (paramTypes.length > 1 || (paramTypes.length == 1 && !acceptsContext)) {
                    throw new IllegalStateException("@DaramBatchJob method must accept either no args or DaramBatchContext: " + method);
                }
                method.setAccessible(true);
                handlers.put(jobKey, new BatchHandler(bean, method, acceptsContext));
            }
        }
    }

    /**
     * 주기적 DB 설정 동기화 및 동적 Cron 스케줄 재구성 (Strict DB-first B안)
     */
    @Scheduled(fixedDelayString = "${daram.sdk.batch.sync-interval-ms:5000}")
    public synchronized void syncAndReschedule() {
        if (!initialized || !properties.getBatch().isEnabled() || handlers.isEmpty()) {
            return;
        }

        // 1. 생존 및 보유 핸들러 보고 (DB에 선등록된 job만 활성화 매칭)
        batchClient.registerHandlers(instanceId, new ArrayList<>(handlers.keySet()));

        // 2. DB 설정 목록 조회
        List<BatchConfigSyncDto> remoteConfigs = batchClient.fetchBatchConfigs();
        if (remoteConfigs == null) {
            return; // 통신 실패 시 기존 캐시/스케줄 유지 (Fail-safe)
        }

        Set<String> activeDbKeys = new HashSet<>();
        for (BatchConfigSyncDto cfg : remoteConfigs) {
            if (!handlers.containsKey(cfg.getJobKey())) {
                continue;
            }
            activeDbKeys.add(cfg.getJobKey());
            BatchConfigSyncDto prev = syncedConfigs.get(cfg.getJobKey());

            boolean changed = prev == null
                    || !Objects.equals(prev.getConfigVersion(), cfg.getConfigVersion())
                    || !Objects.equals(prev.getCronExpression(), cfg.getCronExpression())
                    || prev.isEnabled() != cfg.isEnabled();

            syncedConfigs.put(cfg.getJobKey(), cfg);

            if (changed) {
                applySchedule(cfg, prev);
            }
        }

        // DB에서 삭제된 잡이 로컬 스케줄에 남아있으면 스케줄 제거
        for (String existingKey : new ArrayList<>(scheduledTasks.keySet())) {
            if (!activeDbKeys.contains(existingKey)) {
                cancelSchedule(existingKey);
                syncedConfigs.remove(existingKey);
                log.info("[Daram Batch] Removed schedule for deleted jobKey={}", existingKey);
            }
        }
    }

    private void applySchedule(BatchConfigSyncDto cfg, BatchConfigSyncDto prev) {
        String jobKey = cfg.getJobKey();
        cancelSchedule(jobKey);

        if (!cfg.isEnabled()) {
            log.info("[Daram Batch] Job '{}' disabled by Kill-Switch (v{}). Schedule paused.",
                    jobKey, cfg.getConfigVersion());
            return;
        }

        String cron = cfg.getCronExpression();
        if (cron == null || cron.isBlank()) {
            log.info("[Daram Batch] Job '{}' set to manual-only (no cron, v{}).", jobKey, cfg.getConfigVersion());
            return;
        }

        try {
            CronTrigger trigger = new CronTrigger(cron.trim());
            ScheduledFuture<?> future = taskScheduler.schedule(
                    () -> executeScheduled(jobKey),
                    trigger
            );
            scheduledTasks.put(jobKey, future);
            log.info("[Daram Batch] {} schedule for '{}' -> cron='{}' (v{})",
                    prev == null ? "Registered" : "Rescheduled", jobKey, cron, cfg.getConfigVersion());
        } catch (Exception e) {
            log.error("[Daram Batch] Invalid cron expression '{}' for job '{}': {}", cron, jobKey, e.getMessage());
        }
    }

    private void cancelSchedule(String jobKey) {
        ScheduledFuture<?> existing = scheduledTasks.remove(jobKey);
        if (existing != null) {
            existing.cancel(false); // 현재 실행 중인 작업은 강제 중단하지 않고 다음 트리거만 해제
        }
    }

    /**
     * 수동 실행 및 중단 명령 폴링 (Command Pull)
     */
    @Scheduled(fixedDelayString = "${daram.sdk.batch.command-poll-interval-ms:3000}")
    public void pollAndExecuteCommands() {
        if (!initialized || !properties.getBatch().isEnabled() || handlers.isEmpty()) {
            return;
        }

        List<BatchCommandDto> commands = batchClient.claimCommands(instanceId, new ArrayList<>(handlers.keySet()));
        for (BatchCommandDto cmd : commands) {
            if (cmd.getCommandType() == BatchCommandType.RUN) {
                log.info("[Daram Batch] Claimed MANUAL RUN commandId={} for jobKey={} by={}",
                        cmd.getCommandId(), cmd.getJobKey(), cmd.getRequestedBy());
                workerExecutor.submit(() -> executeInternal(
                        cmd.getJobKey(),
                        BatchTriggerType.MANUAL,
                        cmd.getRequestedBy(),
                        cmd.getCommandId(),
                        cmd.getParamsJson()
                ));
            } else if (cmd.getCommandType() == BatchCommandType.STOP) {
                handleStopCommand(cmd);
            }
        }
    }

    private void handleStopCommand(BatchCommandDto cmd) {
        boolean matched = false;
        if (cmd.getTargetExecutionId() != null && activeContexts.containsKey(cmd.getTargetExecutionId())) {
            activeContexts.get(cmd.getTargetExecutionId()).requestStop();
            matched = true;
            log.warn("[Daram Batch] Requested graceful STOP for executionId={} by={}",
                    cmd.getTargetExecutionId(), cmd.getRequestedBy());
        } else {
            for (DaramBatchContext ctx : activeContexts.values()) {
                if (ctx.getJobKey().equals(cmd.getJobKey())) {
                    ctx.requestStop();
                    matched = true;
                }
            }
        }
        if (!matched) {
            log.debug("[Daram Batch] STOP command {} ignored (no matching active execution on this worker)", cmd.getCommandId());
        }
    }

    private void executeScheduled(String jobKey) {
        BatchConfigSyncDto cfg = syncedConfigs.get(jobKey);
        String defaultParams = cfg != null ? cfg.getDefaultParamsJson() : null;
        executeInternal(jobKey, BatchTriggerType.SCHEDULED, "CRON_SCHEDULER", null, defaultParams);
    }

    /**
     * 배치 실행 공통 파이프라인:
     * 1) Kill-Switch 체크 -> 2) 중앙 DB 분산 락 획득 -> 3) RUNNING 보고 -> 4) 실행 -> 5) 결과 보고 & 락 해제
     */
    public void executeInternal(String jobKey, BatchTriggerType triggerType, String triggeredBy,
                                String commandId, String paramsJson) {
        BatchHandler handler = handlers.get(jobKey);
        if (handler == null) {
            log.warn("[Daram Batch] No handler found for jobKey={}", jobKey);
            return;
        }

        BatchConfigSyncDto cfg = syncedConfigs.get(jobKey);
        if (cfg == null) {
            log.warn("[Daram Batch] Job '{}' is not registered in Control Plane DB. Execution skipped (Strict DB-first policy).", jobKey);
            return;
        }

        String executionId = "exec-" + UUID.randomUUID().toString().substring(0, 12);
        Instant startedAt = Instant.now();

        if (!cfg.isEnabled()) {
            report(executionId, commandId, jobKey, triggerType, triggeredBy, paramsJson,
                    BatchExecutionStatus.SKIPPED_KILL_SWITCH, 0, 0, 0,
                    "Kill-Switch로 인해 비활성화되어 실행이 차단되었습니다.", startedAt, Instant.now());
            return;
        }

        String effectiveParams = (paramsJson != null && !paramsJson.isBlank()) ? paramsJson : cfg.getDefaultParamsJson();
        String lockKey = properties.getProjectKey() + ":" + properties.getEnvType().name() + ":" + jobKey;
        boolean lockAcquired = false;

        if (!cfg.isAllowConcurrent()) {
            BatchLockResponse lockResp = batchClient.tryAcquireLock(
                    lockKey, instanceId, properties.getBatch().getLockTtlSeconds());
            if (!lockResp.isAcquired()) {
                log.info("[Daram Batch] Skipped job '{}' due to active distributed lock (owner={})",
                        jobKey, lockResp.getOwnerInstanceId());
                report(executionId, commandId, jobKey, triggerType, triggeredBy, effectiveParams,
                        BatchExecutionStatus.SKIPPED_LOCKED, 0, 0, 0,
                        "다른 워커 인스턴스(" + lockResp.getOwnerInstanceId() + ")가 이미 실행 중입니다.",
                        startedAt, Instant.now());
                return;
            }
            lockAcquired = true;
            heldLocks.add(lockKey);
        }

        DaramBatchContext ctx = new DaramBatchContext(
                executionId, jobKey, triggerType, triggeredBy, effectiveParams, objectMapper);
        activeContexts.put(executionId, ctx);

        ExecutionHeartbeat heartbeat = null;
        try {
            report(executionId, commandId, jobKey, triggerType, triggeredBy, effectiveParams,
                    BatchExecutionStatus.RUNNING, 0, 0, 0, null, startedAt, null);
            heartbeat = startHeartbeat(ctx, commandId, effectiveParams, startedAt, lockAcquired ? lockKey : null);

            log.info("[Daram Batch] Starting job '{}' (execId={}, trigger={}, by={})",
                    jobKey, executionId, triggerType, triggeredBy);

            if (handler.acceptsContext()) {
                handler.method().invoke(handler.bean(), ctx);
            } else {
                handler.method().invoke(handler.bean());
            }

            stopHeartbeat(heartbeat);
            BatchExecutionStatus finalStatus = (ctx.isStopped() || ctx.isStopRequested())
                    ? BatchExecutionStatus.STOPPED
                    : BatchExecutionStatus.COMPLETED;

            report(executionId, commandId, jobKey, triggerType, triggeredBy, effectiveParams,
                    finalStatus,
                    ctx.getProcessedCount().get(), ctx.getSuccessCount().get(), ctx.getFailCount().get(),
                    finalStatus == BatchExecutionStatus.STOPPED ? "관리자 요청으로 안전하게 중단되었습니다." : null,
                    startedAt, Instant.now(), ctx.getMetrics());

            log.info("[Daram Batch] Finished job '{}' -> status={} (processed={}, success={}, fail={})",
                    jobKey, finalStatus, ctx.getProcessedCount().get(), ctx.getSuccessCount().get(), ctx.getFailCount().get());

        } catch (Throwable t) {
            Throwable root = (t instanceof InvocationTargetException ite && ite.getCause() != null) ? ite.getCause() : t;
            String errMsg = root.getClass().getSimpleName() + ": " + root.getMessage();
            log.error("[Daram Batch] Job '{}' failed (execId={}): {}", jobKey, executionId, errMsg, root);
            stopHeartbeat(heartbeat);

            report(executionId, commandId, jobKey, triggerType, triggeredBy, effectiveParams,
                    BatchExecutionStatus.FAILED,
                    ctx.getProcessedCount().get(), ctx.getSuccessCount().get(), ctx.getFailCount().get(),
                    errMsg, startedAt, Instant.now(), ctx.getMetrics());
        } finally {
            stopHeartbeat(heartbeat);
            activeContexts.remove(executionId);
            if (lockAcquired) {
                heldLocks.remove(lockKey);
                batchClient.releaseLock(lockKey, instanceId);
            }
        }
    }

    /**
     * 실행 중 하트비트 시작: 주기마다 (1) 보유 락 TTL 연장 (2) 현재 처리 건수·지표를 RUNNING 으로 보고.
     */
    private ExecutionHeartbeat startHeartbeat(DaramBatchContext ctx, String commandId, String paramsJson,
                                              Instant startedAt, String heldLockKey) {
        long intervalMs = properties.getBatch().getHeartbeatIntervalMs();
        if (intervalMs <= 0) {
            return null;
        }
        ExecutionHeartbeat heartbeat = new ExecutionHeartbeat(ctx, commandId, paramsJson, startedAt, heldLockKey);
        Duration interval = Duration.ofMillis(intervalMs);
        heartbeat.future = taskScheduler.scheduleAtFixedRate(heartbeat::beat, Instant.now().plus(interval), interval);
        return heartbeat;
    }

    private void stopHeartbeat(ExecutionHeartbeat heartbeat) {
        if (heartbeat != null) {
            heartbeat.stop();
        }
    }

    /**
     * 실행 1건의 하트비트. stop() 이후에는 진행 중이던 beat 가 끝날 때까지 기다리고 더 이상 보고하지 않으므로,
     * 최종(COMPLETED/STOPPED/FAILED) 보고 뒤에 RUNNING 보고가 도착해 상태를 되돌리는 경합이 없다.
     */
    private final class ExecutionHeartbeat {
        private final DaramBatchContext ctx;
        private final String commandId;
        private final String paramsJson;
        private final Instant startedAt;
        private final String heldLockKey;
        private volatile ScheduledFuture<?> future;
        private boolean stopped = false;

        private ExecutionHeartbeat(DaramBatchContext ctx, String commandId, String paramsJson,
                                   Instant startedAt, String heldLockKey) {
            this.ctx = ctx;
            this.commandId = commandId;
            this.paramsJson = paramsJson;
            this.startedAt = startedAt;
            this.heldLockKey = heldLockKey;
        }

        private synchronized void beat() {
            if (stopped) {
                return;
            }
            try {
                if (heldLockKey != null) {
                    BatchLockResponse renewed = batchClient.tryAcquireLock(
                            heldLockKey, instanceId, properties.getBatch().getLockTtlSeconds());
                    if (!renewed.isAcquired()) {
                        log.warn("[Daram Batch] Failed to renew lock '{}' for execId={} (owner={}). Will retry next heartbeat.",
                                heldLockKey, ctx.getExecutionId(), renewed.getOwnerInstanceId());
                    }
                }
                report(ctx.getExecutionId(), commandId, ctx.getJobKey(), ctx.getTriggerType(), ctx.getTriggeredBy(),
                        paramsJson, BatchExecutionStatus.RUNNING,
                        ctx.getProcessedCount().get(), ctx.getSuccessCount().get(), ctx.getFailCount().get(),
                        null, startedAt, null, ctx.getMetrics());
            } catch (Exception e) {
                // 하트비트 실패가 잡 실행을 중단시키지 않도록 격리 (다음 주기에 재시도)
                log.warn("[Daram Batch] Heartbeat failed for execId={}: {}", ctx.getExecutionId(), e.getMessage());
            }
        }

        private synchronized void stop() {
            stopped = true;
            ScheduledFuture<?> f = future;
            if (f != null) {
                f.cancel(false);
            }
        }
    }

    private void report(String executionId, String commandId, String jobKey, BatchTriggerType triggerType,
                        String triggeredBy, String paramsJson, BatchExecutionStatus status,
                        long processed, long success, long fail, String errorMessage,
                        Instant startedAt, Instant finishedAt) {
        report(executionId, commandId, jobKey, triggerType, triggeredBy, paramsJson, status,
                processed, success, fail, errorMessage, startedAt, finishedAt, null);
    }

    private void report(String executionId, String commandId, String jobKey, BatchTriggerType triggerType,
                        String triggeredBy, String paramsJson, BatchExecutionStatus status,
                        long processed, long success, long fail, String errorMessage,
                        Instant startedAt, Instant finishedAt, Map<String, Long> metrics) {
        BatchExecutionReportRequest req = BatchExecutionReportRequest.builder()
                .executionId(executionId)
                .commandId(commandId)
                .projectKey(properties.getProjectKey())
                .envType(properties.getEnvType())
                .jobKey(jobKey)
                .triggerType(triggerType)
                .triggeredBy(triggeredBy)
                .instanceId(instanceId)
                .paramsJson(paramsJson)
                .status(status)
                .processedCount(processed)
                .successCount(success)
                .failCount(fail)
                .errorMessage(errorMessage)
                .metrics(metrics == null || metrics.isEmpty() ? null : metrics)
                .startedAt(startedAt)
                .finishedAt(finishedAt)
                .build();
        batchClient.reportExecution(req);
    }

    // 테스트 검증용 패키지/퍼블릭 접근자
    public Map<String, ScheduledFuture<?>> getScheduledTasks() {
        return Collections.unmodifiableMap(scheduledTasks);
    }

    public Set<String> getRegisteredHandlerKeys() {
        return Collections.unmodifiableSet(handlers.keySet());
    }

    @PreDestroy
    public void shutdown() {
        for (String lockKey : heldLocks) {
            batchClient.releaseLock(lockKey, instanceId);
        }
        heldLocks.clear();
        taskScheduler.shutdown();
        workerExecutor.shutdownNow();
    }

    private record BatchHandler(Object bean, Method method, boolean acceptsContext) {}
}
