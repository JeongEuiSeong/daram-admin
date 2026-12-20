package com.daram.admin.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.util.List;

/**
 * 들어오는 요청을 얼마나 믿고 받을지 정한다. 목록은 둘 다 기본이 비어 있다(아무것도 믿지 않음).
 *
 * @param trustedProxyCidrs CF-Connecting-IP 를 믿을 직접 연결 상대의 대역
 * @param allowedOrigins    허용할 Origin 헤더 값(정확히 일치)
 * @param maxRequestBody    요청 본문 최대 크기
 */
@ConfigurationProperties("daram.mcp")
public record McpRequestProperties(
        @DefaultValue List<String> trustedProxyCidrs,
        @DefaultValue List<String> allowedOrigins,
        @DefaultValue("64KB") DataSize maxRequestBody) {
}
