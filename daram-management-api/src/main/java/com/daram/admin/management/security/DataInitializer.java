package com.daram.admin.management.security;

import com.daram.admin.common.enums.AuthType;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.enums.PolicyDataType;
import com.daram.admin.common.enums.RoleType;
import com.daram.admin.common.model.*;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserStatus;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import com.daram.admin.management.service.DraftService;
import com.daram.admin.management.service.PublishService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * 로컬 개발용 샘플 데이터. 계정 비밀번호와 OTP 시크릿이 공개 저장소에 있으므로 운영에서 켜면 안 된다.
 * daram.seed.enabled=true 일 때만 동작하며 local 프로필에서만 켜 둔다.
 */
@Component
@ConditionalOnProperty(name = "daram.seed.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DataInitializer implements CommandLineRunner {

    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final DbEnvelopeSecretProvider secretProvider;
    private final DraftService draftService;
    private final PublishService publishService;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) {
        if (projectRepository.count() > 0) {
            return;
        }
        log.info("Initializing Daram Admin sample data...");

        // 1. 사용자 등록 (금융권 보안 준수 시드 사용자)
        createUser("admin", "DaramMaster2026!#", RoleType.SUPER_ADMIN, 1L, UserStatus.ACTIVE, 0, null, Instant.now(), "JBSWY3DPEHPK3PXP");
        createUser("operator1", "Operator2026!#", RoleType.OPERATOR, 2L, UserStatus.ACTIVE, 0, null, Instant.now(), "JBSWY3DPEHPK3PXQ");
        createUser("locked_user", "Locked2026!#", RoleType.OPERATOR, 2L, UserStatus.LOCKED, 5, Instant.now(), Instant.now().minus(10, ChronoUnit.DAYS), "JBSWY3DPEHPK3PXR");
        createUser("dormant_user", "Dormant2026!#", RoleType.VIEWER, 3L, UserStatus.DORMANT, 0, null, Instant.now().minus(100, ChronoUnit.DAYS), "JBSWY3DPEHPK3PXS");
        createUser("viewer1", "Viewer2026!#", RoleType.VIEWER, 3L, UserStatus.ACTIVE, 0, null, Instant.now(), "JBSWY3DPEHPK3PXT");

        // 2. 프로젝트 등록
        ProjectEntity project = ProjectEntity.builder()
                .projectKey("sample-service")
                .name("Sample Billing & Charging Service")
                .description("전기차 충전 및 과금 결제 연동 서비스")
                .build();
        projectRepository.save(project);

        // 2-1. 프로젝트 멤버십 시드 (V6 이관 규칙과 동일: VIEWER→VIEWER, 그 외→OPERATOR, SUPER_ADMIN 제외)
        for (UserEntity user : userRepository.findAll()) {
            if (user.getRole() == RoleType.SUPER_ADMIN) {
                continue;
            }
            projectMemberRepository.save(ProjectMemberEntity.builder()
                    .projectKey(project.getProjectKey())
                    .userId(user.getId())
                    .projectRole(user.getRole() == RoleType.VIEWER ? ProjectRole.VIEWER : ProjectRole.OPERATOR)
                    .grantedBy("seed")
                    .build());
        }

        // 3. Secret 등록 (DB 암호화)
        String apiKeyRef = secretProvider.storeSecret("sample-service", EnvironmentType.DEV, "PAYMENT_API_KEY", "test-live-key-99887766");

        // 4. 초기 샘플 API 연동 설정 구성
        ExternalSystemModel paymentSystem = ExternalSystemModel.builder()
                .systemId("partner-payment-pg")
                .name("Partner PG Payment System")
                .description("외부 결제 PG사 API")
                .baseUrl("http://localhost:8081/mock-pg")
                .authType(AuthType.API_KEY)
                .secretReference(SecretReference.builder()
                        .refId(apiKeyRef)
                        .secretKey("PAYMENT_API_KEY")
                        .build())
                .defaultHeaders(Map.of("X-Partner-Id", "DARAM_CORP"))
                .defaultResilienceConfig(ResilienceConfig.builder()
                        .connectionTimeoutMs(2000)
                        .readTimeoutMs(4000)
                        .maxRetryAttempts(2)
                        .circuitBreakerEnabled(true)
                        .build())
                .apiGroups(List.of(
                        ApiGroupModel.builder()
                                .groupId("payments")
                                .name("Payment Processing")
                                .apis(List.of(
                                        ApiDefinitionModel.builder()
                                                .apiId("charge")
                                                .name("결제 승인 API")
                                                .httpMethod("POST")
                                                .path("/v1/payments/charge")
                                                .isIdempotent(true)
                                                .idempotencyHeaderName("X-Idempotency-Key")
                                                .build(),
                                        ApiDefinitionModel.builder()
                                                .apiId("status")
                                                .name("결제 조회 API")
                                                .httpMethod("GET")
                                                .path("/v1/payments/{paymentId}")
                                                .build()
                                ))
                                .build()
                ))
                .build();

        FeatureFlagModel newFlowFlag = FeatureFlagModel.builder()
                .flagKey("NEW_CHECKOUT_FLOW")
                .name("신규 결제 흐름 활성화")
                .description("점진적 30% 롤아웃 플래그")
                .enabled(true)
                .rolloutPercentage(30)
                .targetedUserIds(List.of("vip_user_1", "vip_user_2"))
                .build();

        SystemPolicyModel maxAmountPolicy = SystemPolicyModel.builder()
                .policyKey("MAX_DAILY_CHARGE_LIMIT")
                .name("1일 최대 충전 한도")
                .dataType(PolicyDataType.NUMBER)
                .defaultValue("1000000")
                .currentValue("2000000")
                .minNumber(0.0)
                .maxNumber(5000000.0)
                .build();

        ConfigurationSnapshot initialConfig = ConfigurationSnapshot.builder()
                .projectId("sample-service")
                .environment(EnvironmentType.DEV)
                .externalSystems(List.of(paymentSystem))
                .featureFlags(List.of(newFlowFlag))
                .systemPolicies(List.of(maxAmountPolicy))
                .build();

        // 5. Draft 저장, 검증 및 DEV Publish
        draftService.saveOrUpdateDraft("sample-service", EnvironmentType.DEV, initialConfig, "admin");
        draftService.validateDraft("sample-service", EnvironmentType.DEV);
        publishService.publish("sample-service", EnvironmentType.DEV, "admin");

        log.info("Daram Admin sample data initialization completed successfully!");
    }

    private void createUser(String username, String rawPassword, RoleType role, Long groupId,
                           UserStatus status, int failedAttempts, Instant lockedAt, Instant lastLoginAt, String otpSecret) {
        UserEntity user = UserEntity.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .email(username + "@daram.io")
                .role(role)
                .groupId(groupId)
                .status(status)
                .failedLoginAttempts(failedAttempts)
                .lockedAt(lockedAt)
                .lastLoginAt(lastLoginAt)
                .passwordChangedAt(Instant.now())
                .otpSecret(otpSecret)
                .otpEnabled(true)
                .build();
        userRepository.save(user);
    }
}
