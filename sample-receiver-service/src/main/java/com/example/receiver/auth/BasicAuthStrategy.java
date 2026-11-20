package com.example.receiver.auth;

import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.example.receiver.dto.WebhookPayload;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class BasicAuthStrategy implements WebhookAuthStrategy {

    private final SdkSecretResolver secretResolver;

    // 개발/테스트 환경용 클라이언트별 모의 시크릿 (실제 운영 시에는 Daram 관리 콘솔/Secret Manager에서 관리)
    private static final Map<String, String> MOCK_CLIENT_SECRETS = Map.of(
            "client-pg-01", "pg_secret_9999!",
            "client-pg-02", "pg_secret_8888!",
            "partner_admin", "default_password_123"
    );

    @Override
    public boolean supports(HttpServletRequest request) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        return authHeader != null && authHeader.trim().toLowerCase().startsWith("basic ");
    }

    @Override
    public AuthResult authenticate(HttpServletRequest request, WebhookPayload payload) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        try {
            String base64Credentials = authHeader.substring(6).trim();
            byte[] decoded = Base64.getDecoder().decode(base64Credentials);
            String pair = new String(decoded, StandardCharsets.UTF_8);
            String[] parts = pair.split(":", 2);

            if (parts.length != 2) {
                return AuthResult.failure(getAuthType(), "Basic 인증 포맷 오류 (username:password 필요)");
            }

            String clientId = parts[0]; // username을 클라이언트 고유 ID로 사용
            String password = parts[1];

            // 1. Daram 플랫폼 시크릿에서 해당 클라이언트 전용 비밀번호 동적 조회
            String expectedPassword = secretResolver.resolve("WEBHOOK_BASIC_PWD_" + clientId);

            // 2. Daram 시크릿 미등록 시 로컬 모의 저장소 참조 (테스트 지원)
            if (expectedPassword == null) {
                expectedPassword = MOCK_CLIENT_SECRETS.get(clientId);
            }

            // 등록되지 않은 클라이언트 차단
            if (expectedPassword == null) {
                return AuthResult.failure(getAuthType(), "등록되지 않았거나 권한이 없는 클라이언트 시스템입니다: " + clientId);
            }

            // 비밀번호 불일치 차단
            if (!expectedPassword.equals(password)) {
                return AuthResult.failure(getAuthType(), "클라이언트 인증 비밀번호가 일치하지 않습니다: " + clientId);
            }

            return AuthResult.success(getAuthType(), clientId);

        } catch (Exception e) {
            log.warn("Basic authentication error: {}", e.getMessage());
            return AuthResult.failure(getAuthType(), "Basic 인증 디코딩 오류: " + e.getMessage());
        }
    }

    @Override
    public String getAuthType() {
        return "BASIC";
    }
}
