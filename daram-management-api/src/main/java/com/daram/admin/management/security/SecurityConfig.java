package com.daram.admin.management.security;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.sdkauth.SdkAuthAuditThrottle;
import com.daram.admin.management.sdkauth.SdkAuthProperties;
import com.daram.admin.management.sdkauth.SdkClientAuthFilter;
import com.daram.admin.management.sdkauth.SdkKeyService;
import com.daram.admin.management.mcpkey.ClientIpResolver;
import com.daram.admin.management.mcpkey.McpAuditRecorder;
import com.daram.admin.management.mcpkey.McpKeyAuthFilter;
import com.daram.admin.management.mcpkey.McpKeyProperties;
import com.daram.admin.management.mcpkey.McpKeyService;
import com.daram.admin.management.security.delegation.DelegatedAccessService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Clock;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties({SdkAuthProperties.class, CorsProperties.class, McpKeyProperties.class})
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SdkKeyService sdkKeyService,
                                                   SdkAuthProperties sdkAuthProperties,
                                                   AuditLogService auditLogService,
                                                   SdkAuthAuditThrottle sdkAuthAuditThrottle,
                                                   McpKeyService mcpKeyService,
                                                   DelegatedAccessService delegatedAccessService,
                                                   McpKeyProperties mcpKeyProperties,
                                                   ClientIpResolver clientIpResolver,
                                                   McpAuditRecorder mcpAuditRecorder,
                                                   Clock clock) throws Exception {
        // 빈이 아닌 보안 체인 전용 필터(서블릿 필터 중복 등록 방지). 적용 경로는 필터 내부에서 /sync/**, /telemetry/** 로 제한.
        SdkClientAuthFilter sdkClientAuthFilter =
                new SdkClientAuthFilter(sdkKeyService, sdkAuthProperties, auditLogService, sdkAuthAuditThrottle);
        // 같은 방식의 MCP 키 필터. 적용 경로는 필터 내부에서 /mcp/** 로 제한.
        McpKeyAuthFilter mcpKeyAuthFilter = new McpKeyAuthFilter(mcpKeyService, delegatedAccessService,
                mcpKeyProperties, clientIpResolver, mcpAuditRecorder, clock);
        http
                .cors(Customizer.withDefaults()) // corsConfigurationSource 빈(출처 화이트리스트) 사용
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                // API 서버라 로그인 후 원래 요청으로 돌려보내는 저장 요청이 필요 없다. 기본 HttpSessionRequestCache 는
                // 거부된 익명 요청(예: /actuator/env)마다 새 세션(SPRING_SESSION 행 + 쿠키)을 만들어 누구나 DB 를 늘릴 수 있다.
                .requestCache(rc -> rc.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/sync/**").permitAll() // SDK & Runtime Sync 경로는 토큰/인증 자유 접근 (필요 시 API키)
                        .requestMatchers("/api/v1/telemetry/**").permitAll() // Telemetry 수집
                        .requestMatchers("/api/v1/agent/**").permitAll() // Test Agent
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll() // 쿠버네티스 프로브
                        .requestMatchers("/actuator/**", "/h2-console/**").denyAll()
                        .anyRequest().permitAll() // MVP 프로토타입 단계에서는 기본 허용 후 컨트롤러/헤더 기반 RBAC 처리
                )
                .addFilterBefore(sdkClientAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(mcpKeyAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers.frameOptions(f -> f.sameOrigin()));

        return http.build();
    }

    /**
     * 출처 화이트리스트 CORS. 세션 쿠키를 쓰므로 allowCredentials=true 이고, 그 대신 허용 출처는 정확히 일치하는 목록만 둔다
     * (이전의 allowedOriginPatterns("*") + credentials 조합은 임의 사이트에 자격증명 요청을 허용했다).
     */
    @Bean
    public static CorsConfigurationSource corsConfigurationSource(CorsProperties corsProperties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(corsProperties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(1800L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
