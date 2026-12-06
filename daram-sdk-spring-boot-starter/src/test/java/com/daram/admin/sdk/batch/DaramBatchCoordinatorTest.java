package com.daram.admin.sdk.batch;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.BatchTriggerType;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.BatchConfigSyncDto;
import com.daram.admin.common.model.BatchExecutionReportRequest;
import com.daram.admin.common.model.BatchLockResponse;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DaramBatchCoordinatorTest {

    private StubBatchClient stubClient;
    private DaramBatchCoordinator coordinator;
    private AnnotationConfigApplicationContext ctx;

    @BeforeEach
    void setUp() {
        DaramSdkProperties props = new DaramSdkProperties();
        props.setProjectKey("sample-service");
        props.setEnvType(EnvironmentType.DEV);
        ObjectMapper mapper = new ObjectMapper();
        mapper.findAndRegisterModules();

        stubClient = new StubBatchClient(props);
        coordinator = new DaramBatchCoordinator(stubClient, props, mapper, null);

        ctx = new AnnotationConfigApplicationContext();
        ctx.register(TestSampleWorker.class);
        ctx.refresh();

        coordinator.setApplicationContext(ctx);
        coordinator.onApplicationReady();
    }

    @AfterEach
    void tearDown() {
        coordinator.shutdown();
        ctx.close();
    }

    @Test
    @DisplayName("DB Cron 변경 시 재배포 없이 기존 스케줄이 교체되고 Kill-Switch 시 즉시 해제된다")
    void testDynamicCronRescheduleAndKillSwitch() {
        // 1. 초기 Cron v1 등록 확인
        stubClient.configs = List.of(BatchConfigSyncDto.builder()
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("test-job")
                .jobName("테스트 잡")
                .cronExpression("0 0 2 * * *")
                .enabled(true)
                .configVersion(1L)
                .build());
        coordinator.syncAndReschedule();

        ScheduledFuture<?> firstFuture = coordinator.getScheduledTasks().get("test-job");
        assertThat((Object) firstFuture).isNotNull();
        assertThat(firstFuture.isCancelled()).isFalse();

        // 2. v2 Cron 변경 시 기존 Future는 취소되고 새 스케줄이 등록됨
        stubClient.configs = List.of(BatchConfigSyncDto.builder()
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("test-job")
                .jobName("테스트 잡")
                .cronExpression("*/10 * * * * *")
                .enabled(true)
                .configVersion(2L)
                .build());
        coordinator.syncAndReschedule();

        ScheduledFuture<?> secondFuture = coordinator.getScheduledTasks().get("test-job");
        assertThat(firstFuture.isCancelled()).isTrue();
        assertThat((Object) secondFuture).isNotNull().isNotSameAs(firstFuture);
        assertThat(secondFuture.isCancelled()).isFalse();

        // 3. Kill-Switch 비활성화(v3) 시 스케줄이 즉시 제거됨
        stubClient.configs = List.of(BatchConfigSyncDto.builder()
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("test-job")
                .jobName("테스트 잡")
                .cronExpression("*/10 * * * * *")
                .enabled(false)
                .configVersion(3L)
                .build());
        coordinator.syncAndReschedule();

        assertThat(secondFuture.isCancelled()).isTrue();
        assertThat(coordinator.getScheduledTasks()).doesNotContainKey("test-job");
    }

    @Test
    @DisplayName("중앙 DB 분산 락 획득 실패 시 실행하지 않고 SKIPPED_LOCKED 상태를 보고한다")
    void testDistributedLockSkipBehavior() {
        stubClient.configs = List.of(BatchConfigSyncDto.builder()
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("test-job")
                .jobName("테스트 잡")
                .cronExpression("0 0 2 * * *")
                .enabled(true)
                .allowConcurrent(false)
                .configVersion(1L)
                .build());
        coordinator.syncAndReschedule();

        // 다른 인스턴스가 락을 점유한 상황 시뮬레이션
        stubClient.lockAcquired = false;
        stubClient.lockOwner = "other-worker-99";
        int beforeRuns = ctx.getBean(TestSampleWorker.class).runCount.get();

        coordinator.executeInternal("test-job", BatchTriggerType.MANUAL, "admin", "cmd-1", "{}");

        assertThat(ctx.getBean(TestSampleWorker.class).runCount.get()).isEqualTo(beforeRuns);
        assertThat(stubClient.reports).hasSize(1);
        assertThat(stubClient.reports.get(0).getStatus()).isEqualTo(BatchExecutionStatus.SKIPPED_LOCKED);
    }

    @Test
    @DisplayName("잡이 기록한 사용자 지표(metrics)는 기록 순서대로 완료 보고에 포함된다")
    void testCustomMetricsAreReportedOnCompletion() {
        stubClient.configs = List.of(BatchConfigSyncDto.builder()
                .projectKey("sample-service")
                .envType(EnvironmentType.DEV)
                .jobKey("test-job")
                .jobName("테스트 잡")
                .cronExpression("0 0 2 * * *")
                .enabled(true)
                .allowConcurrent(true)
                .configVersion(1L)
                .build());
        coordinator.syncAndReschedule();

        coordinator.executeInternal("test-job", BatchTriggerType.MANUAL, "admin", "cmd-1", "{}");

        BatchExecutionReportRequest finalReport = stubClient.reports.get(stubClient.reports.size() - 1);
        assertThat(finalReport.getStatus()).isEqualTo(BatchExecutionStatus.COMPLETED);
        assertThat(finalReport.getMetrics()).containsExactly(
                java.util.Map.entry("수신 건수", 15L),
                java.util.Map.entry("저장 건수", 12L));
    }

    @Component
    static class TestSampleWorker {
        final AtomicInteger runCount = new AtomicInteger(0);

        @DaramBatchJob(key = "test-job")
        public void runTestJob(DaramBatchContext context) {
            runCount.incrementAndGet();
            context.incrementSuccess();
            context.addMetric("수신 건수", 10);
            context.addMetric("저장 건수", 12);
            context.addMetric("수신 건수", 5);
        }
    }

    static class StubBatchClient extends DaramBatchClient {
        List<BatchConfigSyncDto> configs = List.of();
        final List<BatchExecutionReportRequest> reports = new ArrayList<>();
        boolean lockAcquired = true;
        String lockOwner = "self";

        StubBatchClient(DaramSdkProperties properties) {
            super(properties);
        }

        @Override
        public void registerHandlers(String instanceId, List<String> jobKeys) {
        }

        @Override
        public List<BatchConfigSyncDto> fetchBatchConfigs() {
            return configs;
        }

        @Override
        public void reportExecution(BatchExecutionReportRequest report) {
            reports.add(report);
        }

        @Override
        public BatchLockResponse tryAcquireLock(String lockKey, String instanceId, long ttlSeconds) {
            return BatchLockResponse.builder()
                    .acquired(lockAcquired)
                    .lockKey(lockKey)
                    .ownerInstanceId(lockOwner)
                    .build();
        }

        @Override
        public void releaseLock(String lockKey, String instanceId) {
        }
    }
}
