package com.daram.admin.management.service;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.BatchCommandDto;
import com.daram.admin.common.model.BatchLockRequest;
import com.daram.admin.common.model.BatchLockResponse;
import com.daram.admin.common.model.BatchWorkerRegisterRequest;
import com.daram.admin.management.dto.BatchDto;
import com.daram.admin.management.repository.BatchJobRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class BatchGovernanceServiceTest {

    @Autowired
    private BatchGovernanceService batchGovernanceService;

    @Autowired
    private BatchJobRepository batchJobRepository;

    @Test
    @DisplayName("Strict DB-first (B안): 미등록 워커 jobKey는 자동 생성되지 않고 DB 선등록 메타데이터가 보존되어야 한다")
    void testStrictDbFirstWorkerRegistration() {
        BatchWorkerRegisterRequest req = BatchWorkerRegisterRequest.builder()
                .instanceId("inst-worker-1")
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKeys(List.of("daily-settlement", "unregistered-shadow-job"))
                .build();

        batchGovernanceService.registerWorkerHandlers(req);

        // 등록된 잡은 workerRegistered=true 로 갱신되고 기존 DB 이름은 보존됨
        var registered = batchJobRepository.findByProjectKeyAndEnvTypeAndJobKey(
                "sample-service", EnvironmentType.DEV, "daily-settlement").orElseThrow();
        assertThat(registered.isWorkerRegistered()).isTrue();
        assertThat(registered.getJobName()).isEqualTo("일일 가맹점 정산 배치");

        // DB에 선등록되지 않은 워커 핸들러는 무시되어야 함 (B안)
        assertThat(batchJobRepository.findByProjectKeyAndEnvTypeAndJobKey(
                "sample-service", EnvironmentType.DEV, "unregistered-shadow-job")).isEmpty();
    }

    @Test
    @DisplayName("Admin UI에서 Cron 표현식/이름/설명을 수정하면 문법 검증 후 configVersion이 증가한다")
    void testDynamicCronUpdateAndValidation() {
        var before = batchJobRepository.findByProjectKeyAndEnvTypeAndJobKey(
                "sample-service", EnvironmentType.DEV, "daily-settlement").orElseThrow();
        long prevVersion = before.getConfigVersion();

        // 잘못된 Cron 표현식 차단
        assertThatThrownBy(() -> batchGovernanceService.updateJob(
                "sample-service", EnvironmentType.DEV, "daily-settlement",
                new BatchDto.UpdateBatchJobRequest("수정된 이름", "설명", "INVALID_CRON", false, "{}"),
                "admin"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cron");

        // 유효한 Spring 6필드 Cron 으로 변경
        var updated = batchGovernanceService.updateJob(
                "sample-service", EnvironmentType.DEV, "daily-settlement",
                new BatchDto.UpdateBatchJobRequest("정산 배치 (10초 주기)", "동적 변경 설명", "*/10 * * * * *", false, "{}"),
                "admin");

        assertThat(updated.getCronExpression()).isEqualTo("*/10 * * * * *");
        assertThat(updated.getJobName()).isEqualTo("정산 배치 (10초 주기)");
        assertThat(updated.getConfigVersion()).isEqualTo(prevVersion + 1L);
    }

    @Test
    @DisplayName("중앙 DB 분산 락: 먼저 획득한 인스턴스가 반납하기 전까지 다른 인스턴스의 획득 요청을 차단한다")
    void testCentralDistributedLockContention() {
        String lockKey = "sample-service:DEV:lock-test-" + System.nanoTime();
        BatchLockRequest req1 = BatchLockRequest.builder().lockKey(lockKey).instanceId("inst-A").ttlSeconds(60).build();
        BatchLockRequest req2 = BatchLockRequest.builder().lockKey(lockKey).instanceId("inst-B").ttlSeconds(60).build();

        try {
            BatchLockResponse res1 = batchGovernanceService.acquireLock(req1);
            assertThat(res1.isAcquired()).isTrue();

            BatchLockResponse res2 = batchGovernanceService.acquireLock(req2);
            assertThat(res2.isAcquired()).isFalse();
            assertThat(res2.getOwnerInstanceId()).isEqualTo("inst-A");

            // inst-A가 반납한 뒤 inst-B가 정상 획득
            assertThat(batchGovernanceService.releaseLock(req1)).isTrue();
            BatchLockResponse res2After = batchGovernanceService.acquireLock(req2);
            assertThat(res2After.isAcquired()).isTrue();
        } finally {
            batchGovernanceService.releaseLock(req1);
            batchGovernanceService.releaseLock(req2);
        }
    }

    @Test
    @DisplayName("수동 실행 명령(Command Queue)은 다중 워커 중 단 1개 인스턴스만 원자적으로 선점한다")
    void testAtomicCommandClaim() {
        String cmdId = batchGovernanceService.triggerJob(
                "sample-service", EnvironmentType.DEV, "daily-settlement",
                new BatchDto.TriggerBatchRequest("{\"targetDate\":\"2026-12-01\"}", "테스트"),
                "operator1");
        assertThat(cmdId).isNotBlank();

        List<BatchCommandDto> claimedByA = batchGovernanceService.claimCommands(
                new BatchDto.ClaimCommandsRequest("inst-A", "sample-service", EnvironmentType.DEV, List.of("daily-settlement")));
        List<BatchCommandDto> claimedByB = batchGovernanceService.claimCommands(
                new BatchDto.ClaimCommandsRequest("inst-B", "sample-service", EnvironmentType.DEV, List.of("daily-settlement")));

        assertThat(claimedByA).hasSize(1);
        assertThat(claimedByA.get(0).getCommandId()).isEqualTo(cmdId);
        assertThat(claimedByB).isEmpty();
    }

    @Test
    @DisplayName("Kill-Switch 비활성화(ACTIVE -> KILLED) 시 중단 사유가 없으면 차단되고 사유 입력 시 정상 전환된다")
    void testKillSwitchRequiresReasonWhenDisabling() {
        assertThatThrownBy(() -> batchGovernanceService.toggleJob(
                "sample-service", EnvironmentType.DEV, "daily-settlement", "  ", "admin"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("중단 사유");

        var killed = batchGovernanceService.toggleJob(
                "sample-service", EnvironmentType.DEV, "daily-settlement", "PG사 점검으로 일시 중지", "admin");
        assertThat(killed.isEnabled()).isFalse();

        var reactivated = batchGovernanceService.toggleJob(
                "sample-service", EnvironmentType.DEV, "daily-settlement", "점검 완료 재개", "admin");
        assertThat(reactivated.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("워커가 보고한 사용자 지표(metrics)는 순서를 보존해 저장되고 실행 이력 조회에 노출된다")
    void testExecutionMetricsArePersistedAndListed() {
        java.util.Map<String, Long> metrics = new java.util.LinkedHashMap<>();
        metrics.put("수신 건수", 1466L);
        metrics.put("저장 건수", 1453L);

        batchGovernanceService.reportExecution(com.daram.admin.common.model.BatchExecutionReportRequest.builder()
                .executionId("exec-metrics-1")
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("daily-settlement")
                .triggerType(com.daram.admin.common.enums.BatchTriggerType.MANUAL)
                .triggeredBy("admin")
                .status(com.daram.admin.common.enums.BatchExecutionStatus.COMPLETED)
                .successCount(252)
                .metrics(metrics)
                .build());

        var summary = batchGovernanceService.listExecutions("sample-service", EnvironmentType.DEV, "daily-settlement", 10)
                .stream().filter(e -> "exec-metrics-1".equals(e.getExecutionId())).findFirst().orElseThrow();
        assertThat(summary.getMetrics()).containsExactly(
                java.util.Map.entry("수신 건수", 1466L),
                java.util.Map.entry("저장 건수", 1453L));
    }

    @Autowired
    private com.daram.admin.management.repository.BatchJobExecutionRepository executionRepository;

    private com.daram.admin.common.model.BatchExecutionReportRequest.BatchExecutionReportRequestBuilder runningReport(String execId) {
        return com.daram.admin.common.model.BatchExecutionReportRequest.builder()
                .executionId(execId)
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("daily-settlement")
                .triggerType(com.daram.admin.common.enums.BatchTriggerType.MANUAL)
                .triggeredBy("admin")
                .instanceId("inst-hb")
                .status(com.daram.admin.common.enums.BatchExecutionStatus.RUNNING);
    }

    @Test
    @DisplayName("장시간 실행이라도 최근 하트비트가 있으면 락이 없어도 Worker Lost 로 실패 처리하지 않는다")
    void testRecentHeartbeatPreventsWorkerLost() {
        batchGovernanceService.reportExecution(runningReport("exec-hb-alive")
                .startedAt(java.time.Instant.now().minus(java.time.Duration.ofMinutes(30)))
                .build());
        // 하트비트 없이 오래된 실행 (워커 사망)
        batchGovernanceService.reportExecution(runningReport("exec-hb-dead")
                .startedAt(java.time.Instant.now().minus(java.time.Duration.ofMinutes(30)))
                .build());
        var dead = executionRepository.findByExecutionId("exec-hb-dead").orElseThrow();
        dead.setLastHeartbeatAt(java.time.Instant.now().minus(java.time.Duration.ofMinutes(15)));
        executionRepository.save(dead);

        batchGovernanceService.cleanupExpiredLocksAndStaleCommands();

        assertThat(executionRepository.findByExecutionId("exec-hb-alive").orElseThrow().getStatus())
                .isEqualTo(com.daram.admin.common.enums.BatchExecutionStatus.RUNNING);
        var reaped = executionRepository.findByExecutionId("exec-hb-dead").orElseThrow();
        assertThat(reaped.getStatus()).isEqualTo(com.daram.admin.common.enums.BatchExecutionStatus.FAILED);
        assertThat(reaped.getErrorMessage()).startsWith("Worker Lost");
    }

    @Test
    @DisplayName("진행률 하트비트(RUNNING)는 처리 건수/지표를 갱신하고, Worker Lost 오판은 복구하되 정상 종료 상태는 덮어쓰지 않는다")
    void testRunningHeartbeatUpdatesProgressAndRespectsTerminalStatus() {
        batchGovernanceService.reportExecution(runningReport("exec-hb-progress").build());

        // 진행률 보고
        batchGovernanceService.reportExecution(runningReport("exec-hb-progress")
                .processedCount(120).successCount(118).failCount(2)
                .metrics(new java.util.LinkedHashMap<>(java.util.Map.of("수신 건수", 5000L)))
                .build());
        var progress = batchGovernanceService.listExecutions("sample-service", EnvironmentType.DEV, "daily-settlement", 50)
                .stream().filter(e -> "exec-hb-progress".equals(e.getExecutionId())).findFirst().orElseThrow();
        assertThat(progress.getStatus()).isEqualTo(com.daram.admin.common.enums.BatchExecutionStatus.RUNNING);
        assertThat(progress.getProcessedCount()).isEqualTo(120);
        assertThat(progress.getMetrics()).containsEntry("수신 건수", 5000L);

        // Worker Lost 로 오판된 실행에 하트비트가 도착하면 RUNNING 으로 복구
        var entity = executionRepository.findByExecutionId("exec-hb-progress").orElseThrow();
        entity.setStatus(com.daram.admin.common.enums.BatchExecutionStatus.FAILED);
        entity.setErrorMessage(BatchGovernanceService.WORKER_LOST_MESSAGE);
        entity.setFinishedAt(java.time.Instant.now());
        executionRepository.save(entity);

        batchGovernanceService.reportExecution(runningReport("exec-hb-progress").processedCount(130).build());
        var revived = executionRepository.findByExecutionId("exec-hb-progress").orElseThrow();
        assertThat(revived.getStatus()).isEqualTo(com.daram.admin.common.enums.BatchExecutionStatus.RUNNING);
        assertThat(revived.getErrorMessage()).isNull();
        assertThat(revived.getFinishedAt()).isNull();

        // 정상 종료 후 늦게 도착한 하트비트는 무시
        batchGovernanceService.reportExecution(runningReport("exec-hb-progress")
                .status(com.daram.admin.common.enums.BatchExecutionStatus.COMPLETED)
                .processedCount(200).finishedAt(java.time.Instant.now()).build());
        batchGovernanceService.reportExecution(runningReport("exec-hb-progress").processedCount(150).build());
        var done = executionRepository.findByExecutionId("exec-hb-progress").orElseThrow();
        assertThat(done.getStatus()).isEqualTo(com.daram.admin.common.enums.BatchExecutionStatus.COMPLETED);
        assertThat(done.getProcessedCount()).isEqualTo(200);
    }
}
