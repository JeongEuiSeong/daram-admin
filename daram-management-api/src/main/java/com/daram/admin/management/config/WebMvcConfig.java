package com.daram.admin.management.config;

import com.daram.admin.management.security.interceptor.RbacAccessInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final RbacAccessInterceptor rbacAccessInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(rbacAccessInterceptor)
                .addPathPatterns("/api/v1/**")
                .excludePathPatterns(
                        "/api/v1/auth/login/**",
                        "/api/v1/auth/totp/**",
                        "/api/v1/sync/**",
                        "/api/v1/telemetry/**"
                );
    }
}
