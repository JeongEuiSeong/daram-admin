package com.example.receiver.auth;

import com.example.receiver.dto.WebhookPayload;
import jakarta.servlet.http.HttpServletRequest;

public interface WebhookAuthStrategy {
    /**
     * 현재 요청이 해당 인증 전략에 해당하는지 판단
     */
    boolean supports(HttpServletRequest request);

    /**
     * 인증 수행
     */
    AuthResult authenticate(HttpServletRequest request, WebhookPayload payload);

    /**
     * 인증 방식 명칭 (예: BASIC, API_KEY, BEARER)
     */
    String getAuthType();
}
