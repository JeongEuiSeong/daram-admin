package com.daram.admin.sdk.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.SystemPolicyModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.config.boundary.BoundaryResult;
import com.daram.admin.sdk.config.boundary.BoundaryViolation;
import com.daram.admin.sdk.config.boundary.ConfigBoundaryMode;
import com.daram.admin.sdk.config.boundary.ConfigBoundaryVerifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class PolicyReconcilerTest {

    LocalSnapshotStore store;
    SystemPolicyClient client;
    ConfigBoundaryVerifier verifier;
    PolicyReconciler reconciler;

    @BeforeEach
    void setUp(@TempDir Path dir) {
        DaramSdkProperties props = new DaramSdkProperties();
        props.setLocalCacheDir(dir.toString());
        props.setProjectKey("p");
        props.setEnvType(EnvironmentType.DEV);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        store = new LocalSnapshotStore(props, mapper);
        client = new SystemPolicyClient(store, mapper, List.of(
                DaramPolicyCatalog.of(DaramPolicy.ofString("A", "x"), DaramPolicy.ofString("B", "y"))));
        verifier = mock(ConfigBoundaryVerifier.class);
        when(verifier.getLastResult()).thenReturn(new BoundaryResult(ConfigBoundaryMode.OFF, false, List.of()));
        reconciler = new PolicyReconciler(client, verifier, store);
        store.addUpdateListener(reconciler::onSnapshotUpdated);
    }

    SystemPolicyModel pol(String key, String value) {
        return SystemPolicyModel.builder().policyKey(key).currentValue(value).defaultValue(value).build();
    }

    void load(long version, SystemPolicyModel... policies) {
        store.update(ConfigurationSnapshot.builder().projectId("p").environment(EnvironmentType.DEV)
                .version(version).systemPolicies(new ArrayList<>(List.of(policies))).build());
    }

    @Test
    void noSnapshotUsesFallbackForAllDeclared(CapturedOutput out) {
        reconciler.logStartupSummary();
        assertThat(out.getAll())
                .contains("snapshotVersion=none")
                .contains("declared=2")
                .contains("fallback=[A, B]")
                .contains("missing=[A, B]")
                .contains("[Daram 정책] 스냅샷에 없는 선언 정책: [A, B]");
    }

    @Test
    void startupSummaryIncludesBoundaryResult(CapturedOutput out) {
        when(verifier.getLastResult()).thenReturn(new BoundaryResult(ConfigBoundaryMode.WARN, true,
                List.of(new BoundaryViolation("daram.sdk.env-type", BoundaryViolation.Source.NOT_SET, null))));
        reconciler.logStartupSummary();
        assertThat(out.getAll()).contains("boundary=WARN deployed=true violations=1");
    }

    @Test
    void updateLogsNewlyMissingAndRecovered(CapturedOutput out) {
        load(1, pol("A", "1"), pol("B", "2"));
        reconciler.logStartupSummary();
        int startup = out.getAll().length();
        load(1, pol("A", "1"), pol("B", "2")); // 기동 요약 이후 동일 상태: 로그 없음
        assertThat(out.getAll().substring(startup)).doesNotContain("[Daram 정책]");

        load(2, pol("A", "1"));
        assertThat(out.getAll()).contains("[Daram 정책] 스냅샷에서 사라진 선언 정책: [B]");

        load(3, pol("A", "1"), pol("B", "2"));
        assertThat(out.getAll()).contains("[Daram 정책] 선언 정책 복구: [B]");

        int before = out.getAll().length();
        load(4, pol("A", "1"), pol("B", "2"));
        assertThat(out.getAll().substring(before)).doesNotContain("[Daram 정책]");
    }

    @Test
    void listenerFailureDoesNotBreakSnapshotUpdate(CapturedOutput out) {
        AtomicInteger called = new AtomicInteger();
        store.addUpdateListener(s -> { throw new IllegalStateException("sensitive-boom-text"); });
        store.addUpdateListener(s -> called.incrementAndGet());
        load(7, pol("A", "1"));
        assertThat(store.get().getVersion()).isEqualTo(7L);
        assertThat(called).hasValue(1);
        assertThat(out.getAll()).contains("WARN").contains("IllegalStateException").doesNotContain("sensitive-boom-text");
    }

    @Test
    void summaryNeverContainsPolicyValues(CapturedOutput out) {
        load(1, pol("A", "secret-ish-value"));
        reconciler.logStartupSummary();
        load(2, pol("B", "secret-ish-value"));
        assertThat(out.getAll()).doesNotContain("secret-ish-value");
    }

    @Test
    void mockedPolicyClientWithNullReportNeverThrows() {
        SystemPolicyClient mocked = mock(SystemPolicyClient.class);
        PolicyReconciler r = new PolicyReconciler(mocked, verifier, store);
        r.logStartupSummary();
        r.onSnapshotUpdated(null);
    }

    @Test
    void contextLoadsWithMockedSystemPolicyClient(@TempDir Path dir) {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        com.daram.admin.sdk.config.DaramAutoConfiguration.class))
                .withBean(SystemPolicyClient.class, () -> mock(SystemPolicyClient.class))
                .withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addLast(
                        new org.springframework.core.env.MapPropertySource("t",
                                java.util.Map.of("daram.sdk.env-type", "DEV"))))
                .withPropertyValues("daram.sdk.local-cache-dir=" + dir, "daram.sdk.batch.enabled=false",
                        "daram.sdk.management-url=http://x:8080")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(PolicyReconciler.class));
    }

    @Test
    void snapshotUpdateBeforeStartupSummaryOnlyUpdatesBaselineSilently(CapturedOutput out) {
        // 기동 요약 전(첫 동기화)의 스냅샷 반영은 기준선만 조용히 갱신한다
        load(1, pol("A", "1"), pol("B", "2"));
        assertThat(out.getAll()).doesNotContain("[Daram 정책]");
        reconciler.logStartupSummary();
        assertThat(out.getAll()).contains("snapshotVersion=1").contains("missing=[]")
                .doesNotContain("[Daram 정책]");
    }

    @Test
    void autoConfiguredSummaryRunsAfterFirstSnapshotSync(@TempDir Path dir, CapturedOutput out) throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        byte[] snapshotJson = mapper.writeValueAsBytes(ConfigurationSnapshot.builder().projectId("p")
                .environment(EnvironmentType.DEV).version(42L)
                .systemPolicies(new ArrayList<>(List.of(pol("A", "1"), pol("B", "2")))).build());
        com.daram.admin.sdk.config.DaramRestClientFactory stubFactory = new com.daram.admin.sdk.config.DaramRestClientFactory() {
            @Override
            public org.springframework.web.client.RestClient create(DaramSdkProperties properties) {
                return org.springframework.web.client.RestClient.builder().baseUrl("http://daram.test")
                        .requestFactory((uri, method) -> {
                            org.springframework.mock.http.client.MockClientHttpRequest req =
                                    new org.springframework.mock.http.client.MockClientHttpRequest(method, uri);
                            byte[] body = uri.getPath().endsWith("/sync/snapshot") ? snapshotJson : new byte[0];
                            org.springframework.mock.http.client.MockClientHttpResponse res =
                                    new org.springframework.mock.http.client.MockClientHttpResponse(body,
                                            org.springframework.http.HttpStatus.OK);
                            res.getHeaders().setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
                            req.setResponse(res);
                            return req;
                        }).build();
            }
        };
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        com.daram.admin.sdk.config.DaramAutoConfiguration.class))
                .withBean(com.daram.admin.sdk.config.DaramRestClientFactory.class, () -> stubFactory)
                .withBean(DaramPolicyCatalog.class, () -> DaramPolicyCatalog.of(
                        DaramPolicy.ofString("A", "x"), DaramPolicy.ofString("B", "y")))
                .withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addLast(
                        new org.springframework.core.env.MapPropertySource("t",
                                java.util.Map.of("daram.sdk.env-type", "DEV"))))
                .withPropertyValues("daram.sdk.local-cache-dir=" + dir, "daram.sdk.batch.enabled=false",
                        "daram.sdk.project-key=p", "daram.sdk.management-url=http://daram.test")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    int before = out.getAll().length();
                    ctx.publishEvent(new org.springframework.boot.context.event.ApplicationReadyEvent(
                            new org.springframework.boot.SpringApplication(), new String[0], ctx,
                            java.time.Duration.ZERO));
                    String logged = out.getAll().substring(before);
                    assertThat(logged).contains("Local snapshot updated to version 42")
                            .contains("snapshotVersion=42")
                            .contains("missing=[]")
                            .doesNotContain("스냅샷에 없는 선언 정책")
                            .doesNotContain("선언 정책 복구")
                            .doesNotContain("사라진 선언 정책");
                    assertThat(logged.indexOf("Local snapshot updated to version 42"))
                            .isLessThan(logged.indexOf("[Daram 설정]"));
                });
    }
}
