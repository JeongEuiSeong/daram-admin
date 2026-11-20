package com.example.receiver.auth;

import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.example.receiver.dto.WebhookPayload;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class WebhookAuthManager {

    private final ClientSystemService clientSystemService;
    private final SdkSecretResolver secretResolver;

    /**
     * 클라이언트 시스템 메타데이터와 복수 시크릿(듀얼 키 로테이션) 검증 메서드
     */
    public AuthResult authenticate(HttpServletRequest request, WebhookPayload payload) {
        // 1. 요청 헤더로부터 인증 방식, 클라이언트 ID, 전달된 자격증명 추출
        ExtractedAuth extracted = extractAuth(request, payload);
        if (extracted == null) {
            return AuthResult.failure("NONE",
                    "인증 정보가 누락되었습니다. (Basic, API-Key[X-API-KEY], 또는 Bearer 토큰 중 하나가 필요합니다.)");
        }

        String clientId = extracted.clientId;
        String requestAuthType = extracted.authType;
        String providedCredential = extracted.credential;

        if (clientId == null || clientId.isBlank()) {
            return AuthResult.failure(requestAuthType, "클라이언트 식별자(Client ID)를 확인할 수 없습니다.");
        }

        // 2. 별도 저장된 클라이언트 시스템 정보(메타데이터) 조회
        ClientSystemInfo clientInfo = clientSystemService.findClient(clientId);
        if (clientInfo == null) {
            return AuthResult.failure(requestAuthType, "등록되지 않은 클라이언트 시스템입니다: " + clientId);
        }

        // 3. 클라이언트 전체 활성화 상태 체크
        if (!clientInfo.isEnabled()) {
            return AuthResult.failure(requestAuthType,
                    String.format("비활성화(차단)된 클라이언트 시스템입니다: %s (%s)", clientId, clientInfo.getName()));
        }

        // 4. 클라이언트에 허용된 인증 방식(AuthType) 매칭 검증
        if (!clientInfo.getAuthType().equalsIgnoreCase(requestAuthType)) {
            return AuthResult.failure(requestAuthType,
                    String.format("해당 클라이언트에 허용되지 않은 인증 방식입니다. (허용: %s, 요청: %s)",
                            clientInfo.getAuthType(), requestAuthType));
        }

        // 5. 복수 시크릿 키 검증 (무중단 로테이션 지원: ACTIVE 상태인 모든 키 중 하나라도 일치하면 성공)
        List<ClientSecretItem> activeSecrets = clientInfo.getActiveSecrets();
        if (activeSecrets.isEmpty()) {
            return AuthResult.failure(requestAuthType,
                    "해당 클라이언트에 활성화(ACTIVE)된 유효 시크릿 키가 존재하지 않습니다: " + clientId);
        }

        ClientSecretItem matchedSecret = null;
        for (ClientSecretItem secretItem : activeSecrets) {
            String refId = secretItem.getSecretRefId();

            // Daram 시크릿 매니저 또는 Vault에서 키 조회
            String expectedSecret = secretResolver.resolve(refId);
            if (expectedSecret == null) {
                expectedSecret = clientSystemService.resolveVaultSecret(refId);
            }

            if (expectedSecret != null && expectedSecret.equals(providedCredential)) {
                matchedSecret = secretItem;
                break; // 일치하는 유효 키 발견
            }
        }

        // 일치하는 활성 키가 없는 경우 차단
        if (matchedSecret == null) {
            return AuthResult.failure(requestAuthType,
                    String.format("클라이언트 인증 비밀키가 일치하지 않거나 비활성화된 키입니다: %s", clientId));
        }

        // 6. 성공 시 마지막 사용 시각 갱신 (관리자가 모니터링에서 구 키 잔여 트래픽 확인 가능)
        matchedSecret.setLastUsedAt(Instant.now());

        log.debug("Client [{}] authenticated successfully with key [{}]", clientId, matchedSecret.getKeyId());
        return AuthResult.success(requestAuthType, clientId, clientInfo.getName(), matchedSecret.getKeyId());
    }

    private ExtractedAuth extractAuth(HttpServletRequest request, WebhookPayload payload) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);

        // A. Basic Auth 파싱
        if (authHeader != null && authHeader.trim().toLowerCase().startsWith("basic ")) {
            try {
                String base64Credentials = authHeader.substring(6).trim();
                byte[] decoded = Base64.getDecoder().decode(base64Credentials);
                String pair = new String(decoded, StandardCharsets.UTF_8);
                String[] parts = pair.split(":", 2);
                if (parts.length == 2) {
                    return new ExtractedAuth("BASIC", parts[0], parts[1]);
                }
            } catch (Exception e) {
                log.warn("Basic header parsing failed: {}", e.getMessage());
            }
        }

        // B. API-Key 파싱
        String apiKey = request.getHeader("X-API-KEY");
        if (apiKey == null || apiKey.isBlank()) {
            apiKey = request.getHeader("X-Partner-Key");
        }
        if (apiKey != null && !apiKey.isBlank()) {
            String clientId = request.getHeader("X-Client-Id");
            if (clientId == null || clientId.isBlank()) {
                clientId = payload != null ? payload.getPartnerId() : null;
            }
            return new ExtractedAuth("API_KEY", clientId, apiKey);
        }

        // C. Bearer Token 파싱
        if (authHeader != null && authHeader.trim().toLowerCase().startsWith("bearer ")) {
            String token = authHeader.substring(7).trim();
            String clientId = request.getHeader("X-Client-Id");
            if (clientId == null || clientId.isBlank()) {
                clientId = payload != null ? payload.getPartnerId() : null;
            }
            return new ExtractedAuth("BEARER", clientId, token);
        }

        return null;
    }

    private record ExtractedAuth(String authType, String clientId, String credential) {}
}
