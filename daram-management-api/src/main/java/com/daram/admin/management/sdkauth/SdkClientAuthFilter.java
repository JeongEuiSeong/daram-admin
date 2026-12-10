package com.daram.admin.management.sdkauth;

import com.daram.admin.management.audit.AuditLogService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.transaction.TransactionException;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * /api/v1/sync/**, /api/v1/telemetry/** 의 SDK 클라이언트 키 인증 필터.
 * 빈으로 등록하지 않는다(SecurityConfig 가 보안 필터 체인에만 추가 - 서블릿 필터 중복 등록 방지).
 * 원문 키는 로그/감사/예외 어디에도 남기지 않는다(감사에는 prefix 만).
 */
@Slf4j
public class SdkClientAuthFilter extends OncePerRequestFilter {

    public static final String PRINCIPAL_ATTR = "daram.sdkPrincipal";
    public static final String CLIENT_KEY_HEADER = "X-Daram-Client-Key";
    static final String ANONYMOUS_OPERATOR = "sdk:anonymous";
    static final String AUDIT_AUTH_FAILED = "SDK_AUTH_FAILED";
    static final String WARN_KEYLESS = "SDK_KEYLESS_WARN";

    private static final String BEARER = "bearer ";
    private static final Pattern PREFIX = Pattern.compile("^dk_([A-Za-z0-9]{8})_");
    private static final RequestMatcher SDK_PATHS = new OrRequestMatcher(
            new AntPathRequestMatcher("/api/v1/sync/**"),
            new AntPathRequestMatcher("/api/v1/telemetry/**"));

    private final SdkKeyService keyService;
    private final SdkAuthProperties properties;
    private final AuditLogService auditLogService;
    private final SdkAuthAuditThrottle auditThrottle;

    public SdkClientAuthFilter(SdkKeyService keyService, SdkAuthProperties properties,
                               AuditLogService auditLogService, SdkAuthAuditThrottle auditThrottle) {
        this.keyService = keyService;
        this.properties = properties;
        this.auditLogService = auditLogService;
        this.auditThrottle = auditThrottle;
    }

    public static Optional<SdkPrincipal> principal(HttpServletRequest request) {
        return request.getAttribute(PRINCIPAL_ATTR) instanceof SdkPrincipal p ? Optional.of(p) : Optional.empty();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod()) || !SDK_PATHS.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String rawKey = extractKey(request);
        if (rawKey == null) {
            if (properties.getMode() == SdkAuthMode.ENFORCE) {
                writeError(response, 401, "SDK_AUTH_REQUIRED", "SDK client key is required");
                return;
            }
            String ip = String.valueOf(request.getRemoteAddr());
            if (auditThrottle.shouldAudit(WARN_KEYLESS, ip)) {
                log.warn("[SDK 키 없음 - PERMISSIVE 통과] path={}, ip={}", sanitize(request.getRequestURI()), ip);
            }
            chain.doFilter(request, response);
            return;
        }

        Optional<SdkPrincipal> principal;
        try {
            principal = keyService.authenticate(rawKey);
        } catch (DataAccessException | TransactionException e) {
            // 키 저장소 장애: fail-closed. 메시지는 남기지 않고 타입만 기록한다.
            log.error("[SDK 키 저장소 장애] path={}, error={}", sanitize(request.getRequestURI()),
                    e.getClass().getSimpleName());
            writeError(response, 503, "SDK_AUTH_UNAVAILABLE", "SDK key store is unavailable");
            return;
        } catch (RuntimeException e) {
            // 예기치 못한 오류: fail-closed. authenticate 는 원문 키를 예외 메시지에 넣지 않으므로 스택트레이스를 남긴다.
            log.error("[SDK 인증 처리 오류] path={}", sanitize(request.getRequestURI()), e);
            writeError(response, 503, "SDK_AUTH_UNAVAILABLE", "SDK key store is unavailable");
            return;
        }
        if (principal.isEmpty()) {
            auditFailure(request, rawKey);
            writeError(response, 401, "SDK_AUTH_INVALID", "SDK client key is invalid, revoked or expired");
            return;
        }
        request.setAttribute(PRINCIPAL_ATTR, principal.get());
        chain.doFilter(request, response);
    }

    private static String sanitize(String s) {
        return s == null ? null : s.replaceAll("[\\r\\n]", "_");
    }

    private static String extractKey(HttpServletRequest request) {
        String custom = request.getHeader(CLIENT_KEY_HEADER);
        if (custom != null && !custom.isBlank()) {
            return custom.trim();
        }
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            String token = auth.substring(BEARER.length()).trim();
            if (!token.isEmpty()) {
                return token;
            }
        }
        return null;
    }

    private void auditFailure(HttpServletRequest request, String rawKey) {
        String source = String.valueOf(request.getRemoteAddr());
        if (!auditThrottle.shouldAudit(AUDIT_AUTH_FAILED, source)) {
            return;
        }
        try {
            Matcher m = PREFIX.matcher(rawKey);
            String prefix = m.find() ? "\"" + m.group(1) + "\"" : "null";
            String detail = "{\"reason\":\"INVALID_KEY\",\"keyPrefix\":" + prefix + "}";
            auditLogService.logWithContext(AUDIT_AUTH_FAILED, "SdkAuth", source, ANONYMOUS_OPERATOR, detail,
                    source, request.getHeader("User-Agent"), null, request.getMethod(),
                    request.getRequestURI(), 401, null, null);
        } catch (RuntimeException e) {
            log.error("[감사 로그 실패] SDK_AUTH_FAILED: {}", e.getClass().getSimpleName());
        }
    }

    private static void writeError(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(
                ("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8));
    }
}
