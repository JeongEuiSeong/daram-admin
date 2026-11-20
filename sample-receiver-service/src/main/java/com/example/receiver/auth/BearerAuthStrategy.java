package com.example.receiver.auth;

import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.example.receiver.dto.WebhookPayload;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class BearerAuthStrategy implements WebhookAuthStrategy {

    public static final String HEADER_CLIENT_ID = "X-Client-Id";
    private final SdkSecretResolver secretResolver;

    // 개발/테스트 환경용 클라이언트별 모의 Bearer 토큰
    private static final Map<String, String> MOCK_CLIENT_TOKENS = Map.of(
            "client-oauth-auth", "bearer_token_auth_999",
            "client-oauth-order", "bearer_token_order_888",
            "AUTH_SERVER", "sample_bearer_token_abc123"
    );

    @Override
    public boolean supports(HttpServletRequest request) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        return authHeader != null && authHeader.trim().toLowerCase().startsWith("bearer ");
    }

    @Override
    public AuthResult authenticate(HttpServletRequest request, WebhookPayload payload) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        try {
            String token = authHeader.substring(7).trim();
            if (token.isBlank()) {
                return AuthResult.failure(getAuthType(), "Bearer 토큰 값이 비어있습니다.");
            }

            // 클라이언트 식별자 추출 (X-Client-Id 또는 partnerId)
            String clientId = request.getHeader(HEADER_CLIENT_ID);
            if (clientId == null || clientId.isBlank()) {
                if (payload != null && payload.getPartnerId() != null) {
                    clientId = payload.getPartnerId();
                } else {
                    clientId = "AUTH_SERVER"; // 기본 fallback
                }
            }

            // 1. Daram 시크릿에서 해당 클라이언트 전용 Bearer 토큰 조회
            String expectedToken = secretResolver.resolve("WEBHOOK_BEARER_" + clientId);

            // 2. 테스트용 모의 토큰 fallback
            if (expectedToken == null) {
                expectedToken = MOCK_CLIENT_TOKENS.get(clientId);
            }

            if (expectedToken == null) {
                return AuthResult.failure(getAuthType(), "등록되지 않았거나 권한이 없는 클라이언트 시스템입니다: " + clientId);
            }

            if (!expectedToken.equals(token)) {
                return AuthResult.failure(getAuthType(), "클라이언트 Bearer 토큰이 일치하지 않습니다: " + clientId);
            }

            return AuthResult.success(getAuthType(), clientId);

        } catch (Exception e) {
            log.warn("Bearer authentication error: {}", e.getMessage());
            return AuthResult.failure(getAuthType(), "Bearer 인증 오류: " + e.getMessage());
        }
    }

    @Override
    public String getAuthType() {
        return "BEARER";
    }
}
