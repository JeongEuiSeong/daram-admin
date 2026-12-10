package com.daram.admin.sdk.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.client.RestClient;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 관리 서버(Management Plane)와 통신하는 모든 SDK HTTP 클라이언트의 공통 RestClient 팩토리.
 * baseUrl 과 SDK 클라이언트 키 헤더(X-Daram-Client-Key)를 기본값으로 주입한다.
 * 키 값은 로그/예외 메시지에 절대 남기지 않는다.
 */
@Slf4j
public class DaramRestClientFactory {

    public static final String CLIENT_KEY_HEADER = "X-Daram-Client-Key";

    private final AtomicBoolean missingKeyWarned = new AtomicBoolean(false);

    public RestClient create(DaramSdkProperties properties) {
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.getManagementUrl());
        String key = properties.getClientKey();
        if (key == null || key.isBlank()) {
            if (missingKeyWarned.compareAndSet(false, true)) {
                log.warn("daram.sdk.client-key 미설정: 관리 서버가 ENFORCE 모드면 연동이 거부됩니다");
            }
        } else {
            builder.defaultHeader(CLIENT_KEY_HEADER, key.trim());
        }
        return builder.build();
    }
}
