package com.daram.admin.sdk.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 관리 서버(Management Plane)와 통신하는 모든 SDK HTTP 클라이언트의 공통 RestClient 팩토리.
 * baseUrl 과 SDK 클라이언트 키 헤더(X-Daram-Client-Key)를 기본값으로 주입한다.
 * 요청과 응답은 항상 JSON 이다.
 * 키 값은 로그/예외 메시지에 절대 남기지 않는다.
 */
@Slf4j
public class DaramRestClientFactory {

    public static final String CLIENT_KEY_HEADER = "X-Daram-Client-Key";

    private final AtomicBoolean missingKeyWarned = new AtomicBoolean(false);

    public RestClient create(DaramSdkProperties properties) {
        // 형식을 지정하지 않으면 Spring 6.2 는 앱에 XML 변환기가 있을 때 본문을 XML 로 보내고, 관리 서버가 415 로 거부한다.
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(properties.getManagementUrl())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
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
