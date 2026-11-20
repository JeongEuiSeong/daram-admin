package com.example.receiver.auth;

import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.example.receiver.dto.WebhookPayload;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class ApiKeyAuthStrategy implements WebhookAuthStrategy {

    public static final String HEADER_API_KEY = "X-API-KEY";
    public static final String HEADER_CLIENT_ID = "X-Client-Id";
    public static final String HEADER_PARTNER_KEY = "X-Partner-Key";

    private final SdkSecretResolver secretResolver;

    // 개발/테스트 환경용 클라이언트별 모의 시크릿
    private static final Map<String, String> MOCK_CLIENT_KEYS = Map.of(
            "client-logistics-01", "logi_key_1111",
            "client-logistics-02", "logi_key_2222",
            "PARTNER_IOT_01", "sample_api_key_xyz"
    );

    @Override
    public boolean supports(HttpServletRequest request) {
        return request.getHeader(HEADER_API_KEY) != null || request.getHeader(HEADER_PARTNER_KEY) != null;
    }

    @Override
    public AuthResult authenticate(HttpServletRequest request, WebhookPayload payload) {
        // 1. 클라이언트 식별자(Client ID) 추출: X-Client-Id 헤더 우선, 없으면 Payload의 partnerId 참조
        String clientId = request.getHeader(HEADER_CLIENT_ID);
        if (clientId == null || clientId.isBlank()) {
            if (payload != null && payload.getPartnerId() != null) {
                clientId = payload.getPartnerId();
            }
        }

        if (clientId == null || clientId.isBlank()) {
            return AuthResult.failure(getAuthType(), "클라이언트 식별자(X-Client-Id 헤더 또는 partnerId)가 필요합니다.");
        }

        String apiKey = request.getHeader(HEADER_API_KEY);
        if (apiKey == null || apiKey.isBlank()) {
            apiKey = request.getHeader(HEADER_PARTNER_KEY);
        }

        if (apiKey == null || apiKey.isBlank()) {
            return AuthResult.failure(getAuthType(), "API Key가 누락되었습니다.");
        }

        // 2. Daram 시크릿에서 해당 클라이언트 전용 API-Key 동적 조회
        String expectedApiKey = secretResolver.resolve("WEBHOOK_API_KEY_" + clientId);

        // 3. 테스트용 모의 키 fallback
        if (expectedApiKey == null) {
            expectedApiKey = MOCK_CLIENT_KEYS.get(clientId);
        }

        if (expectedApiKey == null) {
            return AuthResult.failure(getAuthType(), "등록되지 않았거나 권한이 없는 클라이언트 시스템입니다: " + clientId);
        }

        if (!expectedApiKey.equals(apiKey)) {
            return AuthResult.failure(getAuthType(), "클라이언트 API Key가 일치하지 않습니다: " + clientId);
        }

        return AuthResult.success(getAuthType(), clientId);
    }

    @Override
    public String getAuthType() {
        return "API_KEY";
    }
}
