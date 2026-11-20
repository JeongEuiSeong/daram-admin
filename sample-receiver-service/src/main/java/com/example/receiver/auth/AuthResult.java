package com.example.receiver.auth;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class AuthResult {
    private final boolean authenticated;
    private final String authType;     // BASIC, API_KEY, BEARER
    private final String principal;    // 클라이언트 ID
    private final String clientName;   // 클라이언트 명칭
    private final String usedKeyId;    // 이번 요청에 성공 매칭된 시크릿 키 ID (예: key-v1, key-v2)
    private final String errorMessage;

    public static AuthResult success(String authType, String principal, String clientName, String usedKeyId) {
        return AuthResult.builder()
                .authenticated(true)
                .authType(authType)
                .principal(principal)
                .clientName(clientName)
                .usedKeyId(usedKeyId)
                .build();
    }

    public static AuthResult success(String authType, String principal, String clientName) {
        return success(authType, principal, clientName, "default");
    }

    public static AuthResult success(String authType, String principal) {
        return success(authType, principal, principal, "default");
    }

    public static AuthResult failure(String authType, String errorMessage) {
        return AuthResult.builder()
                .authenticated(false)
                .authType(authType)
                .errorMessage(errorMessage)
                .build();
    }
}
