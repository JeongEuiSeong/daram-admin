package com.daram.admin.agent.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 상태 확인을 뺀 에이전트 API 전체에 토큰을 요구한다. */
@Configuration
@EnableConfigurationProperties(AgentSecurityProperties.class)
@RequiredArgsConstructor
public class AgentSecurityConfig implements WebMvcConfigurer {

    public static final String TOKEN_HEADER = "X-Daram-Agent-Token";

    private final AgentSecurityProperties properties;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String token = request.getHeader(TOKEN_HEADER);
                if (token != null && MessageDigest.isEqual(bytes(token), bytes(properties.token()))) {
                    return true;
                }
                response.setStatus(HttpStatus.UNAUTHORIZED.value());
                return false;
            }
        }).addPathPatterns("/api/v1/agent/**").excludePathPatterns("/api/v1/agent/health");
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
