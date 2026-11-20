package com.daram.admin.sdk.auth;

import com.daram.admin.common.enums.AuthType;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

@Component
public class DaramAuthProvider {

    public void applyAuth(HttpHeaders headers, AuthType authType, String secretValue, Map<String, String> extra) {
        if (authType == null || authType == AuthType.NO_AUTH || secretValue == null) {
            return;
        }

        switch (authType) {
            case API_KEY -> {
                String headerName = (extra != null && extra.containsKey("apiKeyHeader"))
                        ? extra.get("apiKeyHeader")
                        : "X-API-KEY";
                headers.set(headerName, secretValue);
            }
            case BASIC -> {
                String encoded = Base64.getEncoder().encodeToString(secretValue.getBytes(StandardCharsets.UTF_8));
                headers.set(HttpHeaders.AUTHORIZATION, "Basic " + encoded);
            }
            case BEARER, OAUTH2_CLIENT_CREDENTIALS -> {
                headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + secretValue);
            }
            case MTLS -> {
                // mTLS는 SSLContext 레벨에서 처리되거나 헤더로 클라이언트 인증서 지문 전달
            }
        }
    }
}
