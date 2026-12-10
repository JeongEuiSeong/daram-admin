package com.daram.admin.management.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 관리 API CORS 허용 출처(정확히 일치하는 origin 목록).
 * 세션 쿠키(자격증명)를 허용하므로 와일드카드("*")와 빈 값은 버린다. 목록이 비면 교차 출처 요청을 모두 거부한다.
 * 같은 출처로 서비스되는 운영 UI와 Origin 헤더가 없는 SDK 서버 간 호출은 CORS 대상이 아니므로 이 목록과 무관하다.
 */
@Slf4j
@ConfigurationProperties(prefix = "daram.security.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        List<String> source = allowedOrigins == null ? List.of() : allowedOrigins;
        if (source.stream().anyMatch(o -> o != null && o.trim().equals("*"))) {
            log.warn("[CORS] 자격증명 허용 정책에서는 와일드카드 origin(*)을 쓸 수 없어 무시합니다.");
        }
        allowedOrigins = source.stream()
                .filter(o -> o != null && !o.isBlank())
                .map(String::trim)
                .filter(o -> !o.equals("*"))
                .distinct()
                .toList();
    }
}
