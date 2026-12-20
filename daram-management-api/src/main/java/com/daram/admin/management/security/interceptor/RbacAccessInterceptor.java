package com.daram.admin.management.security.interceptor;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.security.project.ProjectAccessService;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.service.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 금융권 수준 RBAC 인가 차단 인터셉터
 * - 세션 검증 (15분 타임아웃 / 유효성)
 * - SUPER_ADMIN: 전체 허용 (보관된 프로젝트에 대한 쓰기만 409, 프로젝트 관리 API 제외)
 * - 그 외: 프로젝트 단위 역할(project_members) 검사 + 전역 허용 목록. 판정 불가 시 403 (fail-closed)
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RbacAccessInterceptor implements HandlerInterceptor {

    private final AntPathMatcher pathMatcher = new AntPathMatcher();
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;
    private final ProjectAccessService projectAccessService;
    private final ProjectRepository projectRepository;
    private final ProjectKeyExtractor projectKeyExtractor;

    private static final String ADMIN_PATH = "/api/v1/admin/**";
    private static final String ADMIN_PROJECTS_PATH = "/api/v1/admin/projects/**";

    /** 비 SUPER_ADMIN 전역 허용 목록: 경로 패턴 → 허용 HTTP 메서드 */
    private static final Map<String, Set<String>> GLOBAL_ALLOWLIST = Map.of(
            "/api/v1/projects", Set.of("GET"),
            "/api/v1/projects/*", Set.of("GET"),
            "/api/v1/auth/session", Set.of("GET", "POST"),
            "/api/v1/auth/logout", Set.of("GET", "POST"),
            "/api/v1/auth/page-access", Set.of("GET", "POST"),
            "/api/v1/batches/cron-preview", Set.of("GET"),
            "/api/v1/auth/users", Set.of("GET", "POST"),
            "/api/v1/auth/me", Set.of("GET"),
            "/api/v1/auth/me/**", Set.of("POST"),
            "/api/v1/auth/me/mcp-keys", Set.of("GET")
    );

    /** 임시 비밀번호로 로그인한 세션이 쓸 수 있는 경로 → 메서드 (그 외는 403 PASSWORD_CHANGE_REQUIRED) */
    private static final Map<String, Set<String>> PASSWORD_CHANGE_ALLOWLIST = Map.of(
            "/api/v1/auth/logout", Set.of("GET", "POST"),
            "/api/v1/auth/me", Set.of("GET"),
            "/api/v1/auth/me/password", Set.of("POST")
    );

    private static final List<String> PUBLIC_PATHS = List.of(
            "/api/v1/auth/login/**",
            "/api/v1/auth/totp/**",
            "/api/v1/auth/session",
            "/api/v1/sync/**",
            "/api/v1/telemetry/**",
            "/api/v1/agent/**",
            "/api/v1/mcp/**", // 세션이 아니라 McpKeyAuthFilter 가 키로 인증한다
            "/actuator/**",
            "/error",
            "/h2-console/**"
    );

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String uri = request.getRequestURI();
        String method = request.getMethod();

        // 1. CORS Preflight 요청 허용
        if ("OPTIONS".equalsIgnoreCase(method)) {
            return true;
        }

        // 2. 공개 API 패스 허용
        for (String pattern : PUBLIC_PATHS) {
            if (pathMatcher.match(pattern, uri)) {
                return true;
            }
        }

        // 3. 세션 및 로그인 사용자 검증
        HttpSession session = request.getSession(false);
        AuthDto.LoginSuccessResponse user = session != null
                ? (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY)
                : null;

        if (user == null) {
            log.warn("[미인증 차단] URI: {}, IP: {}", uri, request.getRemoteAddr());
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(objectMapper.writeValueAsString(Map.of(
                    "status", 401,
                    "error", "UNAUTHORIZED",
                    "message", "로그인이 필요하거나 세션(15분 유휴)이 만료되었습니다."
            )));
            return false;
        }

        // 매칭된 핸들러 패턴(없으면 원본 URI). 경로 정규화 차이(;matrix, 인코딩 등)로 인한 판정 우회를 막는다.
        String handlerPattern = handlerPattern(request, uri);

        // 임시 비밀번호로 로그인한 세션: 비밀번호를 바꾸기 전에는 역할과 관계없이 변경 관련 경로만 허용
        if (user.isMustChangePassword() && !isAllowed(PASSWORD_CHANGE_ALLOWLIST, handlerPattern, method)) {
            writeError(response, HttpStatus.FORBIDDEN, "PASSWORD_CHANGE_REQUIRED",
                    "임시 비밀번호로 로그인했습니다. 비밀번호를 먼저 변경하세요.");
            return false;
        }

        boolean isWriteMethod = isWriteMethod(method);

        // 4. 최고 관리자 (SUPER_ADMIN)는 모든 API 접근 허용 (단, 보관된 프로젝트에 대한 쓰기는 409)
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            if (isWriteMethod && handler instanceof HandlerMethod hm
                    && !pathMatcher.match(ADMIN_PROJECTS_PATH, handlerPattern)
                    && isArchived(projectKeyExtractor.extract(request, hm))) {
                writeError(response, HttpStatus.CONFLICT, "PROJECT_ARCHIVED",
                        "보관된 프로젝트는 변경할 수 없습니다. 먼저 프로젝트를 복구하세요.");
                return false;
            }
            return true;
        }

        // 5. 관리자 전용 API(/api/v1/admin/**)는 프로젝트 역할과 무관하게 SUPER_ADMIN 전용
        if (pathMatcher.match(ADMIN_PATH, uri) || pathMatcher.match(ADMIN_PATH, handlerPattern)) {
            return deny(request, response, user, null, "SUPER_ADMIN 전용 API");
        }

        // 6. 컨트롤러 핸들러가 아닌 요청(정적 리소스 등)은 프로젝트 검사 대상 아님
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        // 7. 프로젝트 단위 인가: 매 요청 DB 조회(project_members), 세션 캐시 없음 → 회수 즉시 반영
        Optional<String> projectKey = projectKeyExtractor.extract(request, handlerMethod);
        if (projectKey.isPresent()) {
            Optional<ProjectRole> role = projectAccessService.roleOf(user.getUserId(), projectKey.get());
            if (role.isEmpty()) {
                return deny(request, response, user, projectKey.get(), "프로젝트 멤버가 아니거나 비활성 프로젝트");
            }
            if (isWriteMethod && !role.get().canWrite()) {
                return deny(request, response, user, projectKey.get(), "쓰기 권한 없음 (" + role.get() + ")");
            }
            return true;
        }

        // 8. 프로젝트를 특정할 수 없는 요청: @ProjectAgnostic + 전역 허용 목록만 통과 (fail-closed)
        if (isProjectAgnostic(handlerMethod) && isGloballyAllowed(method, handlerPattern)) {
            return true;
        }
        return deny(request, response, user, null, "프로젝트를 특정할 수 없거나 SUPER_ADMIN 전용 API");
    }

    private static String handlerPattern(HttpServletRequest request, String uri) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern instanceof String p ? p : uri;
    }

    private static boolean isWriteMethod(String method) {
        return "POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)
                || "DELETE".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method);
    }

    private boolean isArchived(Optional<String> projectKey) {
        return projectKey
                .flatMap(projectRepository::findByProjectKey)
                .map(p -> p.getStatus() == ProjectStatus.ARCHIVED)
                .orElse(false);
    }

    private static boolean isProjectAgnostic(HandlerMethod handlerMethod) {
        return handlerMethod.hasMethodAnnotation(ProjectAgnostic.class)
                || AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), ProjectAgnostic.class);
    }

    /** 비 SUPER_ADMIN에게 허용되는 프로젝트 무관 API. 여기 없는 @ProjectAgnostic API는 SUPER_ADMIN 전용. */
    private boolean isGloballyAllowed(String method, String path) {
        String m = method.toUpperCase();
        return GLOBAL_ALLOWLIST.entrySet().stream()
                .anyMatch(e -> e.getValue().contains(m) && pathMatcher.match(e.getKey(), path));
    }

    private boolean deny(HttpServletRequest request, HttpServletResponse response,
                         AuthDto.LoginSuccessResponse user, String projectKey, String reason) throws IOException {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        log.warn("[인가 거부 403] 사용자 '{}' 프로젝트 '{}' [{} {}] - {}", user.getUsername(), projectKey, method, uri, reason);

        try {
            auditLogService.logWithContext("PROJECT_ACCESS_DENIED",
                    projectKey != null ? "Project" : "ApiEndpoint", projectKey != null ? projectKey : uri,
                    user.getUsername(), String.format("Blocked %s %s: %s", method, uri, reason),
                    request.getRemoteAddr(), request.getHeader("User-Agent"), null, method, uri, 403, null, null);
        } catch (RuntimeException e) {
            // 감사 로그 실패가 거부 판정을 바꾸지 않도록 한다 (차단은 계속 유지).
            log.error("[감사 로그 실패] PROJECT_ACCESS_DENIED 기록 실패: {} {}", method, uri, e);
        }

        writeError(response, HttpStatus.FORBIDDEN, "FORBIDDEN",
                "접근 권한이 없습니다. (해당 프로젝트 또는 API에 대한 권한이 없습니다.)");
        return false;
    }

    private boolean isAllowed(Map<String, Set<String>> allowlist, String path, String method) {
        for (Map.Entry<String, Set<String>> e : allowlist.entrySet()) {
            if (pathMatcher.match(e.getKey(), path) && e.getValue().contains(method.toUpperCase())) {
                return true;
            }
        }
        return false;
    }

    private void writeError(HttpServletResponse response, HttpStatus status, String error, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of(
                "status", status.value(),
                "error", error,
                "message", message
        )));
    }
}
