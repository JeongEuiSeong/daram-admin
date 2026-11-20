package com.daram.admin.sdk;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.enums.PolicyDataType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.FeatureFlagModel;
import com.daram.admin.common.model.ResilienceConfig;
import com.daram.admin.common.model.SystemPolicyModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.flag.FeatureFlagClient;
import com.daram.admin.sdk.policy.SystemPolicyClient;
import com.daram.admin.sdk.resilience.DaramResilienceExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DaramSdkTests {

    private LocalSnapshotStore snapshotStore;
    private FeatureFlagClient featureFlagClient;
    private SystemPolicyClient systemPolicyClient;
    private DaramResilienceExecutor resilienceExecutor;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        DaramSdkProperties properties = new DaramSdkProperties();
        properties.setLocalCacheDir(tempDir.toString());
        properties.setProjectKey("test-proj");
        properties.setEnvType(EnvironmentType.DEV);

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
        snapshotStore = new LocalSnapshotStore(properties, objectMapper);
        featureFlagClient = new FeatureFlagClient(snapshotStore);
        systemPolicyClient = new SystemPolicyClient(snapshotStore, objectMapper);
        resilienceExecutor = new DaramResilienceExecutor();

        // 테스트용 스냅샷 로드
        ConfigurationSnapshot snapshot = ConfigurationSnapshot.builder()
                .projectId("test-proj")
                .environment(EnvironmentType.DEV)
                .version(10L)
                .featureFlags(List.of(
                        FeatureFlagModel.builder()
                                .flagKey("NEW_CHECKOUT_FLOW")
                                .enabled(true)
                                .rolloutPercentage(30)
                                .targetedUserIds(List.of("vip_alice"))
                                .build()
                ))
                .systemPolicies(List.of(
                        SystemPolicyModel.builder()
                                .policyKey("MAX_CHARGE_AMOUNT")
                                .dataType(PolicyDataType.NUMBER)
                                .defaultValue("100000")
                                .currentValue("500000")
                                .build()
                ))
                .build();
        snapshotStore.update(snapshot);
    }

    @Test
    @DisplayName("LocalSnapshotStore는 메모리 및 로컬 디스크에 최신 버전을 유지해야 한다")
    void snapshotStoreVerification() {
        assertThat(snapshotStore.getCurrentVersion()).isEqualTo(10L);
        assertThat(snapshotStore.get().getProjectId()).isEqualTo("test-proj");
    }

    @Test
    @DisplayName("FeatureFlagClient는 화이트리스트 사용자 및 퍼센트 롤아웃을 평가해야 한다")
    void featureFlagEvaluation() {
        // 1. 화이트리스트 사용자
        boolean aliceResult = featureFlagClient.evaluate("NEW_CHECKOUT_FLOW", "vip_alice", null);
        assertThat(aliceResult).isTrue();

        // 2. 일반 사용자 평가 (동일 ID는 항상 동일 결과 반환)
        boolean bobResult1 = featureFlagClient.evaluate("NEW_CHECKOUT_FLOW", "user_bob", null);
        boolean bobResult2 = featureFlagClient.evaluate("NEW_CHECKOUT_FLOW", "user_bob", null);
        assertThat(bobResult1).isEqualTo(bobResult2);

        // 3. 존재하지 않는 플래그
        boolean nonExistent = featureFlagClient.evaluate("UNKNOWN_FLAG", "user_bob", null);
        assertThat(nonExistent).isFalse();
    }

    @Test
    @DisplayName("SystemPolicyClient는 타입 안전하게 정책 값을 조회해야 한다")
    void systemPolicyEvaluation() {
        Integer maxCharge = systemPolicyClient.getInt("MAX_CHARGE_AMOUNT", 0);
        assertThat(maxCharge).isEqualTo(500000);

        String unknownVal = systemPolicyClient.getString("NON_EXISTENT_POLICY", "DEFAULT_VAL");
        assertThat(unknownVal).isEqualTo("DEFAULT_VAL");
    }

    @Test
    @DisplayName("ResilienceExecutor는 멱등성이 없는 POST 요청의 임의 재시도를 제한해야 한다")
    void resilienceNonIdempotentProtection() {
        ResilienceConfig config = ResilienceConfig.builder()
                .maxRetryAttempts(3)
                .build();

        AtomicInteger callCount = new AtomicInteger(0);

        // 멱등성 없는(isIdempotent=false) POST 요청에서 예외 발생 시 재시도 1회만 시도하고 즉시 중단되는지 검증
        assertThatThrownBy(() -> resilienceExecutor.execute(
                "charge-api",
                "POST",
                false, // NOT idempotent
                config,
                () -> {
                    callCount.incrementAndGet();
                    throw new RuntimeException("Payment network error");
                }
        )).isInstanceOf(RuntimeException.class);

        assertThat(callCount.get()).isEqualTo(1); // 재시도 없이 1회만 호출되어 안전 보장!
    }

    @Test
    @DisplayName("ResilienceExecutor는 멱등성 있는 GET 요청의 경우 설정된 재시도 횟수만큼 재시도해야 한다")
    void resilienceIdempotentRetry() {
        ResilienceConfig config = ResilienceConfig.builder()
                .maxRetryAttempts(3)
                .initialBackoffMs(10L)
                .build();

        AtomicInteger callCount = new AtomicInteger(0);

        assertThatThrownBy(() -> resilienceExecutor.execute(
                "query-api",
                "GET",
                true, // idempotent
                config,
                () -> {
                    callCount.incrementAndGet();
                    throw new RuntimeException("Transient timeout error");
                }
        )).isInstanceOf(RuntimeException.class);

        assertThat(callCount.get()).isEqualTo(3); // 3회 재시도 수행 확인
    }
}
