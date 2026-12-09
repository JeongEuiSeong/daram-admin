package com.daram.admin.management.security.interceptor;

import com.daram.admin.management.security.project.ProjectKeyResolver;
import com.daram.admin.management.security.project.ProjectScoped;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;
import java.util.Optional;

/**
 * 요청에서 대상 projectKey를 추출한다. 순서: URI 템플릿 변수 → 쿼리 파라미터 → {@link ProjectScoped} resolver.
 *
 * <p>쿼리 파라미터는 핸들러가 {@code @RequestParam("projectKey")}를 실제로 선언한 경우에만 신뢰한다.
 * 그렇지 않으면 프로젝트와 무관한 API에 {@code ?projectKey=내프로젝트}를 덧붙여 전역 허용 목록 검사를 우회할 수 있다.
 * 같은 이름의 파라미터가 여러 개면 컨트롤러가 받는 값과 판정 값이 어긋날 수 있으므로 추출 실패(=거부)로 처리한다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ProjectKeyExtractor {

    static final String PROJECT_KEY = "projectKey";

    private final ApplicationContext applicationContext;

    public Optional<String> extract(HttpServletRequest request, HandlerMethod handler) {
        Map<String, String> uriVariables = uriVariables(request);

        String fromPath = uriVariables.get(PROJECT_KEY);
        if (fromPath != null) {
            return Optional.of(fromPath);
        }

        if (declaresProjectKeyParam(handler)) {
            String[] values = request.getParameterValues(PROJECT_KEY);
            if (values != null && values.length == 1 && !values[0].isBlank()) {
                return Optional.of(values[0]);
            }
            return Optional.empty();
        }

        ProjectScoped scoped = handler.getMethodAnnotation(ProjectScoped.class);
        if (scoped != null) {
            return resolveWith(scoped.resolver(), uriVariables);
        }
        return Optional.empty();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> uriVariables(HttpServletRequest request) {
        Object attr = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        return attr instanceof Map<?, ?> map ? (Map<String, String>) map : Map.of();
    }

    private static boolean declaresProjectKeyParam(HandlerMethod handler) {
        for (MethodParameter p : handler.getMethodParameters()) {
            RequestParam rp = p.getParameterAnnotation(RequestParam.class);
            if (rp != null && (PROJECT_KEY.equals(rp.value()) || PROJECT_KEY.equals(rp.name()))) {
                return true;
            }
        }
        return false;
    }

    private Optional<String> resolveWith(Class<? extends ProjectKeyResolver> type, Map<String, String> uriVariables) {
        try {
            return applicationContext.getBean(type).resolve(uriVariables);
        } catch (BeansException e) {
            // 설정 오류여도 fail-closed: 추출 실패로 처리되어 403이 된다.
            log.error("[프로젝트 스코프] resolver 빈을 찾을 수 없음: {}", type.getName(), e);
            return Optional.empty();
        }
    }
}
