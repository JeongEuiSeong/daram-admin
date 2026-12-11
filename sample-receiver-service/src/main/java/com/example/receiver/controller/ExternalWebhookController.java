package com.example.receiver.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.FeatureFlagModel;
import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.flag.FeatureFlagClient;
import com.daram.admin.sdk.policy.SystemPolicyClient;
import com.daram.admin.sdk.telemetry.TelemetryClient;
import com.daram.admin.sdk.telemetry.TelemetryClient.TelemetryRecord;
import com.example.receiver.auth.AuthResult;
import com.example.receiver.auth.ClientSecretItem;
import com.example.receiver.auth.ClientSystemService;
import com.example.receiver.auth.WebhookAuthManager;
import com.example.receiver.config.ReceiverPolicies;
import com.example.receiver.dto.WebhookPayload;
import com.example.receiver.dto.WebhookResponse;
import com.example.receiver.filter.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inbound")
@RequiredArgsConstructor
@Slf4j
public class ExternalWebhookController {

    private final FeatureFlagClient featureFlagClient;
    private final SystemPolicyClient systemPolicyClient;
    private final SdkSecretResolver secretResolver;
    private final TelemetryClient telemetryClient;
    private final LocalSnapshotStore snapshotStore;
    private final WebhookAuthManager authManager;
    private final ClientSystemService clientSystemService;

    /**
     * SDK 동기화 상태 및 현재 정책/플래그 값 조회
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getStatus() {
        Map<String, Object> status = new HashMap<>();
        status.put("service", "sample-receiver-service");
        status.put("maintenance_mode", systemPolicyClient.get(ReceiverPolicies.MAINTENANCE_MODE));
        status.put("webhook_enabled", featureFlagClient.isEnabled("inbound_webhook_enabled"));
        status.put("rate_limit_tps", systemPolicyClient.get(ReceiverPolicies.RATE_LIMIT_TPS));
        status.put("snapshot_loaded", snapshotStore.get() != null);
        if (snapshotStore.get() != null) {
            status.put("snapshot_version", snapshotStore.get().getVersion());
        }
        status.put("supported_auth_types", new String[]{"BASIC", "API_KEY", "BEARER"});
        status.put("timestamp", Instant.now().toString());
        return ResponseEntity.ok(status);
    }

    /**
     * [무중단 키 로테이션] 1. 특정 클라이언트의 키 목록 및 사용 이력 조회
     */
    @GetMapping("/clients/{clientId}/keys")
    public ResponseEntity<List<ClientSecretItem>> getClientKeys(@PathVariable("clientId") String clientId) {
        List<ClientSecretItem> keys = clientSystemService.getClientSecrets(clientId);
        return ResponseEntity.ok(keys);
    }

    /**
     * [무중단 키 로테이션] 2. 신규 시크릿 키 추가 발급 (A, B 동시 ACTIVE 상태 진입)
     */
    @PostMapping("/clients/{clientId}/keys/rotate")
    public ResponseEntity<ClientSecretItem> rotateSecret(
            @PathVariable("clientId") String clientId,
            @RequestBody RotateKeyRequest request) {

        ClientSecretItem newKey = clientSystemService.issueNewSecret(
                clientId, request.getKeyId(), request.getSecretRefId(), request.getPlainValue());
        return ResponseEntity.ok(newKey);
    }

    /**
     * [무중단 키 로테이션] 3. 구 시크릿 키 비활성화 (B 정상동작 확인 후 A 비활성화)
     */
    @PostMapping("/clients/{clientId}/keys/{keyId}/disable")
    public ResponseEntity<Map<String, Object>> disableSecret(
            @PathVariable("clientId") String clientId,
            @PathVariable("keyId") String keyId) {

        boolean disabled = clientSystemService.disableSecret(clientId, keyId);
        return ResponseEntity.ok(Map.of(
                "clientId", clientId,
                "disabledKeyId", keyId,
                "success", disabled,
                "message", disabled ? "시크릿 키가 안전하게 비활성화(DISABLED)되었습니다." : "키를 찾을 수 없습니다."
        ));
    }

    /**
     * 외부 파트너사 데이터 수신 (Inbound Webhook)
     */
    @PostMapping("/events")
    public ResponseEntity<WebhookResponse> receiveEvent(
            HttpServletRequest request,
            @RequestBody WebhookPayload payload) {

        long startTime = System.currentTimeMillis();
        // Filter에서 발급/계승된 공통 Trace ID 우선 사용 (응답 헤더와 바디 100% 일치)
        String traceId = (String) request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        if (traceId == null || traceId.isBlank()) {
            traceId = payload.getTraceId() != null ? payload.getTraceId() : UUID.randomUUID().toString();
        }
        int statusCode = HttpStatus.OK.value();
        String errorMsg = null;
        boolean isSuccess = true;
        String clientId = payload.getPartnerId() != null ? payload.getPartnerId() : "UNKNOWN";
        String usedKeyId = null;

        try {
            log.info("Incoming webhook event from partner: {}, eventType: {}, traceId: {}",
                    payload.getPartnerId(), payload.getEventType(), traceId);

            // 1. 점검 모드 정책(System Policy) 체크
            if (systemPolicyClient.get(ReceiverPolicies.MAINTENANCE_MODE)) {
                statusCode = HttpStatus.SERVICE_UNAVAILABLE.value();
                errorMsg = "시스템 유지보수 점검 중입니다.";
                isSuccess = false;
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .body(WebhookResponse.builder()
                                .success(false)
                                .message(errorMsg)
                                .traceId(traceId)
                                .processedAt(Instant.now())
                                .build());
            }

            // 2. 기능 플래그 / 킬스위치(Feature Flag) 평가
            if (isFlagExplicitlyDisabled("inbound_webhook_enabled")) {
                statusCode = HttpStatus.FORBIDDEN.value();
                errorMsg = "Inbound Webhook 수신 기능이 긴급 차단(Kill-Switch)되었습니다.";
                isSuccess = false;
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(WebhookResponse.builder()
                                .success(false)
                                .message(errorMsg)
                                .traceId(traceId)
                                .processedAt(Instant.now())
                                .build());
            }

            // 3. 다중 시크릿 및 클라이언트 인증 검증 (듀얼 키 로테이션 지원)
            AuthResult authResult = authManager.authenticate(request, payload);
            if (!authResult.isAuthenticated()) {
                statusCode = HttpStatus.UNAUTHORIZED.value();
                errorMsg = authResult.getErrorMessage();
                isSuccess = false;

                var responseBuilder = ResponseEntity.status(HttpStatus.UNAUTHORIZED);
                if ("BASIC".equals(authResult.getAuthType()) || "NONE".equals(authResult.getAuthType())) {
                    responseBuilder.header(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"Daram Webhook\"");
                }

                return responseBuilder.body(WebhookResponse.builder()
                        .success(false)
                        .message("인증 실패: " + errorMsg)
                        .traceId(traceId)
                        .processedAt(Instant.now())
                        .build());
            }

            clientId = authResult.getPrincipal();
            usedKeyId = authResult.getUsedKeyId();

            log.info("Authenticated successfully. Client: {}, AuthType: {}, UsedKey: {}",
                    clientId, authResult.getAuthType(), usedKeyId);

            // 4. 비즈니스 로직 수행
            log.info("Processing webhook business logic for data: {}", payload.getData());

            return ResponseEntity.ok(WebhookResponse.builder()
                    .success(true)
                    .message(String.format("이벤트가 정상적으로 수신 및 처리되었습니다. (클라이언트: %s [%s], 인증키: %s)",
                            authResult.getClientName(), authResult.getPrincipal(), usedKeyId))
                    .traceId(traceId)
                    .usedKeyId(usedKeyId)
                    .processedAt(Instant.now())
                    .build());

        } catch (Exception e) {
            statusCode = HttpStatus.INTERNAL_SERVER_ERROR.value();
            errorMsg = e.getMessage();
            isSuccess = false;
            log.error("Webhook processing error: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(WebhookResponse.builder()
                            .success(false)
                            .message("서버 내부 오류: " + e.getMessage())
                            .traceId(traceId)
                            .processedAt(Instant.now())
                            .build());

        } finally {
            long duration = System.currentTimeMillis() - startTime;

            // 5. Daram 플랫폼에 수신 및 처리 결과 비동기 텔레메트리 전송
            telemetryClient.recordCall(TelemetryRecord.builder()
                    .correlationId(traceId)
                    .traceId(traceId)
                    .envType(EnvironmentType.DEV)
                    .systemId(clientId)
                    .apiId(payload.getEventType() != null ? payload.getEventType() : "WEBHOOK_EVENT")
                    .httpMethod("POST")
                    .endpoint("/api/v1/inbound/events")
                    .statusCode(statusCode)
                    .responseTimeMs(duration)
                    .isSuccess(isSuccess)
                    .errorMessage(errorMsg)
                    .isTest(false)
                    .requestBody(payload.toString())
                    .build());
        }
    }

    private boolean isFlagExplicitlyDisabled(String flagKey) {
        ConfigurationSnapshot snapshot = snapshotStore.get();
        if (snapshot == null) return false;
        FeatureFlagModel flag = snapshot.findFeatureFlag(flagKey);
        return flag != null && Boolean.FALSE.equals(flag.getEnabled());
    }

    @Data
    public static class RotateKeyRequest {
        private String keyId;
        private String secretRefId;
        private String plainValue;
    }
}
