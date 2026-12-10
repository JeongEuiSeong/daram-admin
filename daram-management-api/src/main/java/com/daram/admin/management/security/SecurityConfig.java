package com.daram.admin.management.security;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.sdkauth.SdkAuthAuditThrottle;
import com.daram.admin.management.sdkauth.SdkAuthProperties;
import com.daram.admin.management.sdkauth.SdkClientAuthFilter;
import com.daram.admin.management.sdkauth.SdkKeyService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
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

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(SdkAuthProperties.class)
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SdkKeyService sdkKeyService,
                                                   SdkAuthProperties sdkAuthProperties,
                                                   AuditLogService auditLogService,
                                                   SdkAuthAuditThrottle sdkAuthAuditThrottle) throws Exception {
        // 빈이 아닌 보안 체인 전용 필터(서블릿 필터 중복 등록 방지). 적용 경로는 필터 내부에서 /sync/**, /telemetry/** 로 제한.
        SdkClientAuthFilter sdkClientAuthFilter =
                new SdkClientAuthFilter(sdkKeyService, sdkAuthProperties, auditLogService, sdkAuthAuditThrottle);
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/sync/**").permitAll() // SDK & Runtime Sync 경로는 토큰/인증 자유 접근 (필요 시 API키)
                        .requestMatchers("/api/v1/telemetry/**").permitAll() // Telemetry 수집
                        .requestMatchers("/api/v1/agent/**").permitAll() // Test Agent
                        .requestMatchers("/actuator/**", "/h2-console/**").permitAll()
                        .anyRequest().permitAll() // MVP 프로토타입 단계에서는 기본 허용 후 컨트롤러/헤더 기반 RBAC 처리
                )
                .addFilterBefore(sdkClientAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers.frameOptions(f -> f.disable())); // h2-console 허용

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
