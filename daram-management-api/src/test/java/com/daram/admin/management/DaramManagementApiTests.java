package com.daram.admin.management;

import com.daram.admin.common.enums.DraftStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.*;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.OutboxEventEntity;
import com.daram.admin.management.repository.ConfigurationDraftRepository;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.OutboxEventRepository;
import com.daram.admin.management.service.ApprovalService;
import com.daram.admin.management.service.DraftService;
import com.daram.admin.management.service.PublishService;
import com.daram.admin.management.service.merger.ConfigurationMergeService;
import com.daram.admin.management.service.validator.StaticValidationService;
import com.daram.admin.management.service.validator.StaticValidationService.ValidationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class DaramManagementApiTests {

    @Autowired
    private ConfigurationMergeService mergeService;

    @Autowired
    private StaticValidationService validationService;

    @Autowired
    private DraftService draftService;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private PublishService publishService;

    @Autowired
    private ConfigurationSnapshotRepository snapshotRepository;

    @Autowired
    private ConfigurationDraftRepository draftRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    @DisplayName("계층적 설정 상속(Global -> Project -> Environment) 및 Override가 정확히 병합되어야 한다")
    void testConfigurationHierarchyMerge() {
        // Global: 기본 타임아웃 3000ms, 공통 헤더
        ConfigurationSnapshot global = ConfigurationSnapshot.builder()
                .externalSystems(List.of(
                        ExternalSystemModel.builder()
                                .systemId("sys-1")
                                .baseUrl("https://global.api.com")
                                .defaultHeaders(new java.util.HashMap<>(Map.of("X-Global", "TRUE")))
                                .defaultResilienceConfig(ResilienceConfig.builder().connectionTimeoutMs(3000).readTimeoutMs(5000).build())
                                .build()
                ))
                .build();

        // Project: readTimeout 7000ms 로 override
        ConfigurationSnapshot project = ConfigurationSnapshot.builder()
                .externalSystems(List.of(
                        ExternalSystemModel.builder()
                                .systemId("sys-1")
                                .defaultHeaders(new java.util.HashMap<>(Map.of("X-Project", "PROJECT_A")))
                                .defaultResilienceConfig(ResilienceConfig.builder().readTimeoutMs(7000).build())
                                .build()
                ))
                .build();

        // Environment: DEV 환경 baseUrl override
        ConfigurationSnapshot env = ConfigurationSnapshot.builder()
                .projectId("proj-a")
                .environment(EnvironmentType.DEV)
                .externalSystems(List.of(
                        ExternalSystemModel.builder()
                                .systemId("sys-1")
                                .baseUrl("https://dev.api.com")
                                .build()
                ))
                .build();

        ConfigurationSnapshot merged = mergeService.mergeHierarchy(global, project, env);

        assertThat(merged.getExternalSystems()).hasSize(1);
        ExternalSystemModel sys = merged.getExternalSystems().get(0);
        assertThat(sys.getBaseUrl()).isEqualTo("https://dev.api.com"); // Env Override
        assertThat(sys.getDefaultHeaders()).containsEntry("X-Global", "TRUE");
        assertThat(sys.getDefaultHeaders()).containsEntry("X-Project", "PROJECT_A");
        assertThat(sys.getDefaultResilienceConfig().getConnectionTimeoutMs()).isEqualTo(3000); // Global 상속
        assertThat(sys.getDefaultResilienceConfig().getReadTimeoutMs()).isEqualTo(7000); // Project Override
    }

    @Test
    @DisplayName("정적 검증기는 잘못된 URL 형식이나 음수 타임아웃을 차단해야 한다")
    void testStaticValidation() {
        ConfigurationSnapshot invalidSnapshot = ConfigurationSnapshot.builder()
                .externalSystems(List.of(
                        ExternalSystemModel.builder()
                                .systemId("invalid-sys")
                                .baseUrl("ftp://invalid-scheme.com") // Invalid Scheme
                                .defaultResilienceConfig(ResilienceConfig.builder().connectionTimeoutMs(-100).build()) // Negative timeout
                                .build()
                ))
                .build();

        ValidationResult result = validationService.validate(invalidSnapshot, "sample-service", EnvironmentType.DEV);
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("BaseUrl must start with http:// or https://"));
        assertThat(result.errors()).anyMatch(e -> e.contains("ConnectionTimeout must be > 0"));
    }

    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /** Admin UI(ApiConfigPage)가 Draft 로 저장하는 JSON 형태 그대로 */
    private static final String UI_DRAFT_JSON = """
            {
              "projectId": "ysg",
              "environment": "DEV",
              "externalSystems": [{
                "systemId": "molit-openapi",
                "name": "국토교통부 OpenAPI",
                "baseUrl": "https://apis.data.go.kr",
                "authType": "%s",
                "secretReference": {"refId": "%s", "providerType": "DB_ENCRYPTED", "secretKey": "MOLIT_SERVICE_KEY"},
                "apiGroups": [{
                  "groupId": "default",
                  "name": "기본 API 그룹",
                  "apis": [{
                    "apiId": "apt-sale-trade-dev",
                    "name": "아파트 매매 실거래가 상세",
                    "httpMethod": "GET",
                    "path": "/1613000/RTMSDataSvcAptTradeDev/getRTMSDataSvcAptTradeDev",
                    "contentType": "application/xml",
                    "headers": {"Accept": "application/xml"},
                    "isIdempotent": true,
                    "enabled": true,
                    "resilienceConfig": {"connectionTimeoutMs": 3000, "readTimeoutMs": 10000, "maxRetryAttempts": 3, "circuitBreakerEnabled": true, "rateLimitRps": 5}
                  }]
                }]
              }],
              "featureFlags": [],
              "systemPolicies": []
            }
            """;

    @Test
    @DisplayName("Admin UI 가 저장하는 인증/시크릿/헤더 JSON 은 백엔드 모델로 손실 없이 역직렬화되어야 한다")
    void testUiDraftJsonDeserializesWithAuthSecretAndHeaders() throws Exception {
        ConfigurationSnapshot snapshot = objectMapper.readValue(
                UI_DRAFT_JSON.formatted("NO_AUTH", "sec-any"), ConfigurationSnapshot.class);

        ExternalSystemModel sys = snapshot.getExternalSystems().get(0);
        assertThat(sys.getAuthType()).isEqualTo(com.daram.admin.common.enums.AuthType.NO_AUTH);
        assertThat(sys.getSecretReference().getRefId()).isEqualTo("sec-any");
        assertThat(sys.getSecretReference().getProviderType())
                .isEqualTo(com.daram.admin.common.enums.SecretProviderType.DB_ENCRYPTED);

        ApiDefinitionModel api = snapshot.findApiDefinition("apt-sale-trade-dev");
        assertThat(api.getContentType()).isEqualTo("application/xml");
        assertThat(api.getHeaders()).containsEntry("Accept", "application/xml");
        assertThat(api.getResilienceConfig().getRateLimitRps()).isEqualTo(5);
    }

    @Test
    @DisplayName("과거 UI 의 비표준 인증 값(NONE)은 백엔드 AuthType enum 으로 역직렬화될 수 없다 (UI 정합성 회귀 방지)")
    void testLegacyUiAuthTypeIsRejected() {
        assertThatThrownBy(() -> objectMapper.readValue(
                UI_DRAFT_JSON.formatted("NONE", "sec-any"), ConfigurationSnapshot.class))
                .isInstanceOf(com.fasterxml.jackson.databind.exc.InvalidFormatException.class);
    }

    @Test
    @DisplayName("시스템 단위 secretReference 가 DB 에 없는 Ref 를 가리키면 정적 검증에서 차단해야 한다")
    void testSystemSecretReferenceMustExist() throws Exception {
        ConfigurationSnapshot snapshot = objectMapper.readValue(
                UI_DRAFT_JSON.formatted("NO_AUTH", "sec-does-not-exist"), ConfigurationSnapshot.class);

        ValidationResult result = validationService.validate(snapshot, "sample-service", EnvironmentType.DEV);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.contains("sec-does-not-exist") && e.contains("molit-openapi"));
    }

    @Test
    @DisplayName("PROD 승인 워크플로에서 작성자 본인의 승인(Self-approval)은 원천 차단되어야 한다")
    void testProhibitSelfApprovalInProd() {
        String projectKey = "sample-service";
        ConfigurationSnapshot snapshot = ConfigurationSnapshot.builder()
                .projectId(projectKey)
                .environment(EnvironmentType.PROD)
                .externalSystems(List.of(
                        ExternalSystemModel.builder()
                                .systemId("prod-sys")
                                .baseUrl("https://prod.partner.com")
                                .build()
                ))
                .build();

        draftService.saveOrUpdateDraft(projectKey, EnvironmentType.PROD, snapshot, "author_alice");
        draftService.validateDraft(projectKey, EnvironmentType.PROD);
        approvalService.requestApproval(projectKey, EnvironmentType.PROD, "author_alice");

        // 작성자 본인 승인 시도 -> 예외 발생 확인
        assertThatThrownBy(() -> approvalService.approve(projectKey, EnvironmentType.PROD, "author_alice"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("Self-approval is forbidden");

        // 제3자 승인 -> 정상 통과 확인
        ConfigurationDraftEntity approvedDraft = approvalService.approve(projectKey, EnvironmentType.PROD, "admin");
        assertThat(approvedDraft.getStatus()).isEqualTo(DraftStatus.APPROVED);
        assertThat(approvedDraft.getApprovedBy()).isEqualTo("admin");
    }

    @Test
    @DisplayName("Publish 시 불변 스냅샷 버전이 증가하고 Transactional Outbox 이벤트가 기록되어야 한다")
    void testPublishAndOutboxEvent() {
        String projectKey = "sample-service";
        ConfigurationSnapshot snapshot = ConfigurationSnapshot.builder()
                .projectId(projectKey)
                .environment(EnvironmentType.QA)
                .externalSystems(List.of(
                        ExternalSystemModel.builder()
                                .systemId("qa-sys")
                                .baseUrl("https://qa.partner.com")
                                .build()
                ))
                .build();

        draftService.saveOrUpdateDraft(projectKey, EnvironmentType.QA, snapshot, "operator_kim");
        draftService.validateDraft(projectKey, EnvironmentType.QA);

        ConfigurationSnapshotEntity published = publishService.publish(projectKey, EnvironmentType.QA, "operator_kim");

        assertThat(published.getVersion()).isNotNull();
        assertThat(published.getSnapshotHash()).isNotNull();

        // Outbox 이벤트 기록 확인
        List<OutboxEventEntity> outboxEvents = outboxEventRepository.findByProcessedFalseOrderByCreatedAtAsc();
        assertThat(outboxEvents).anyMatch(e -> e.getAggregateId().equals(published.getSnapshotId()));
    }
}
