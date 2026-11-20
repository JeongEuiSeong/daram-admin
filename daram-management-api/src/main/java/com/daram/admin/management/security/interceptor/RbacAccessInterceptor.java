package com.daram.admin.management.security.interceptor;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.service.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;
import java.util.Map;

/**
 * 금융권 수준 RBAC 인가 차단 인터셉터
 * - 세션 검증 (15분 타임아웃 / 유효성)
 * - 사용자 그룹에 허용되지 않은 API 엔드포인트 접근 시 백엔드 차원에서 무조건 403 Forbidden 차단!
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RbacAccessInterceptor implements HandlerInterceptor {

    private final AntPathMatcher pathMatcher = new AntPathMatcher();
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;

    private static final List<String> PUBLIC_PATHS = List.of(
            "/api/v1/auth/login/**",
            "/api/v1/auth/totp/**",
            "/api/v1/auth/session",
            "/api/v1/sync/**",
            "/api/v1/telemetry/**",
            "/api/v1/agent/**",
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

        // 4. 최고 관리자 (SUPER_ADMIN)는 모든 API 접근 허용
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            return true;
        }

        // 5. 그룹 기반 API 인가(Authorization) 검증
        boolean isWriteMethod = "POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)
                || "DELETE".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method);

        boolean isAllowed = false;
        if (user.getAllowedMenus() != null) {
            for (AuthDto.MenuPermissionDto menu : user.getAllowedMenus()) {
                if (menu.getApiPatterns() != null) {
                    for (String pattern : menu.getApiPatterns()) {
                        if (pathMatcher.match(pattern.trim(), uri)) {
                            if (isWriteMethod && !menu.isCanWrite()) {
                                // 읽기 전용 권한인데 수정/생성 시도 시 차단
                                continue;
                            }
                            isAllowed = true;
                            break;
                        }
                    }
                }
                if (isAllowed) break;
            }
        }

        if (!isAllowed) {
            log.warn("[인가 거부 403] 사용자 '{}' (그룹: {})의 허용되지 않은 API 호출 차단: [{} {}]",
                    user.getUsername(), user.getGroupCode(), method, uri);

            auditLogService.logWithContext("RBAC_ACCESS_DENIED", "ApiEndpoint", uri, user.getUsername(),
                    String.format("Blocked %s %s for group %s", method, uri, user.getGroupCode()),
                    request.getRemoteAddr(), request.getHeader("User-Agent"), null, method, uri, 403, null, null);

            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(objectMapper.writeValueAsString(Map.of(
                    "status", 403,
                    "error", "FORBIDDEN",
                    "message", "접근 권한이 없습니다. (해당 API 엔드포인트는 소속 그룹에 인가되지 않았습니다.)"
            )));
            return false;
        }

        return true;
    }
}
