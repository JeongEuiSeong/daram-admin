package com.daram.admin.management.security;

import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.security.project.ProjectScoped;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 모든 관리 API 핸들러가 프로젝트 스코프 분류(projectKey 경로 변수/파라미터, @ProjectScoped, @ProjectAgnostic)
 * 중 하나를 갖는지 검증한다. 새 컨트롤러가 분류 없이 추가되면 이 테스트가 실패한다(인터셉터는 fail-closed로 403).
 */
@SpringBootTest
class HandlerProjectScopeCoverageTest {

    private static final List<String> EXEMPT = List.of(
            "/api/v1/sync/**",
            "/api/v1/telemetry/**",
            "/api/v1/agent/**",
            "/api/v1/auth/login/**",
            "/api/v1/auth/totp/**"
    );

    private final AntPathMatcher matcher = new AntPathMatcher();

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    @DisplayName("모든 /api/v1 핸들러는 프로젝트 스코프 분류를 가진다")
    void everyHandlerIsClassified() {
        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : handlerMapping.getHandlerMethods().entrySet()) {
            Set<String> patterns = e.getKey().getPatternValues();
            // 인터셉터 적용 범위(/api/v1/**) 밖의 프레임워크 핸들러(/error 등)는 대상 아님
            if (patterns.stream().noneMatch(p -> p.startsWith("/api/v1/"))) {
                continue;
            }
            if (patterns.stream().allMatch(this::isExempt)) {
                continue;
            }
            checked++;
            HandlerMethod hm = e.getValue();
            boolean classified = patterns.stream().allMatch(p -> p.contains("{projectKey}"))
                    || hasProjectKeyParam(hm)
                    || hm.hasMethodAnnotation(ProjectScoped.class)
                    || hm.hasMethodAnnotation(ProjectAgnostic.class)
                    || AnnotatedElementUtils.hasAnnotation(hm.getBeanType(), ProjectAgnostic.class);
            if (!classified) {
                missing.add(e.getKey() + " -> " + hm.getShortLogMessage());
            }
        }
        assertThat(checked).as("검사 대상 핸들러가 있어야 한다").isGreaterThan(0);
        assertThat(missing).as("프로젝트 스코프 분류 누락 핸들러:\n" + String.join("\n", missing)).isEmpty();
    }

    private boolean isExempt(String pattern) {
        return EXEMPT.stream().anyMatch(ex -> matcher.match(ex, pattern));
    }

    private static boolean hasProjectKeyParam(HandlerMethod hm) {
        for (MethodParameter p : hm.getMethodParameters()) {
            RequestParam rp = p.getParameterAnnotation(RequestParam.class);
            if (rp != null && ("projectKey".equals(rp.value()) || "projectKey".equals(rp.name()))) {
                return true;
            }
        }
        return false;
    }
}
