package com.daram.admin.management.mcpkey;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.sdkauth.SdkAuthAuditThrottle;
import com.daram.admin.management.security.delegation.DelegatedAccessDeniedException;
import com.daram.admin.management.security.delegation.DelegatedAccessService;
import com.daram.admin.management.security.delegation.DelegatedPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * /api/v1/mcp/** 의 MCP 키 인증 필터. 이 경로는 세션을 보지 않고, 키는 이 경로 밖에서 쓰이지 않는다.
 * 빈으로 등록하지 않는다(SecurityConfig 가 보안 필터 체인에만 추가 - 서블릿 필터 중복 등록 방지).
 * CORS preflight 는 앞선 CorsFilter 가 끝내므로 여기서는 OPTIONS 도 예외로 두지 않는다.
 * 원문 키는 로그/감사/예외 어디에도 남기지 않는다(prefix 만).
 */
@Slf4j
public class McpKeyAuthFilter extends OncePerRequestFilter {

    public static final String PRINCIPAL_ATTR = "daram.mcp.principal";
    static final String AUDIT_AUTH_FAILED = "MCP_KEY_AUTH_FAILED";
    static final String AUDIT_ACCESS_DENIED = "MCP_KEY_ACCESS_DENIED";
    static final String ANONYMOUS_OPERATOR = "mcp:anonymous";

    private static final String BEARER = "bearer ";
    private static final Pattern PREFIX = Pattern.compile("^dmk_([A-Za-z0-9]{8})_");
    private static final RequestMatcher MCP_PATHS = new AntPathRequestMatcher("/api/v1/mcp/**");

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int MAX_FAILURES_PER_WINDOW = 20;
    private static final int MAX_TRACKED = 10_000;

    /** audit_logs 컬럼 길이. 넘치면 저장이 실패해 감사가 빠지므로 잘라서 넣는다. */
    private static final int OPERATOR_LEN = 64;
    private static final int CLIENT_IP_LEN = 64;
    private static final int METHOD_LEN = 16;
    private static final int LONG_TEXT_LEN = 512;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final McpKeyService keyService;
    private final DelegatedAccessService delegatedAccessService;
    private final ClientIpResolver clientIpResolver;
    private final AuditLogService auditLogService;
    private final SdkAuthAuditThrottle auditThrottle;
    private final Clock clock;
    private final FixedWindowCounter requestsByKey;
    private final FixedWindowCounter failuresByIp;
    private final FixedWindowCounter failuresByPrefix;

    public McpKeyAuthFilter(McpKeyService keyService, DelegatedAccessService delegatedAccessService,
                            McpKeyProperties properties, ClientIpResolver clientIpResolver,
                            AuditLogService auditLogService, SdkAuthAuditThrottle auditThrottle, Clock clock) {
        this.keyService = keyService;
        this.delegatedAccessService = delegatedAccessService;
        this.clientIpResolver = clientIpResolver;
        this.auditLogService = auditLogService;
        this.auditThrottle = auditThrottle;
        this.clock = clock;
        this.requestsByKey = new FixedWindowCounter(properties.getRequestsPerMinute(), WINDOW, MAX_TRACKED, clock);
        this.failuresByIp = new FixedWindowCounter(MAX_FAILURES_PER_WINDOW, WINDOW, MAX_TRACKED, clock);
        this.failuresByPrefix = new FixedWindowCounter(MAX_FAILURES_PER_WINDOW, WINDOW, MAX_TRACKED, clock);
    }

    public static Optional<DelegatedPrincipal> principal(HttpServletRequest request) {
        return request.getAttribute(PRINCIPAL_ATTR) instanceof DelegatedPrincipal p ? Optional.of(p) : Optional.empty();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !MCP_PATHS.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = clientIpResolver.resolve(request);
        String rawKey = extractKey(request);
        String prefix = prefixOf(rawKey);
        if (failuresByIp.isExhausted(ip) || (prefix != null && failuresByPrefix.isExhausted(prefix))) {
            writeRateLimited(response);
            return;
        }

        DelegatedPrincipal principal = null;
        try {
            principal = rawKey == null ? null : keyService.authenticate(rawKey).orElse(null);
            if (principal == null) {
                rejectInvalidKey(request, response, ip, rawKey, prefix);
                return;
            }
            if (!requestsByKey.tryAcquire(String.valueOf(principal.credentialId()))) {
                writeRateLimited(response);
                return;
            }
            delegatedAccessService.requireActiveOwner(principal);
            delegatedAccessService.requireScope(principal, McpKeyService.SCOPE_REPORTS_READ);
        } catch (DelegatedAccessDeniedException e) {
            auditDenied(request, ip, principal, e);
            writeError(response, e.getStatus(), e.getCode(), e.getMessage());
            return;
        } catch (DataAccessException | TransactionException e) {
            // 저장소 장애: fail-closed. 메시지는 남기지 않고 타입만 기록한다.
            log.error("[MCP 키 저장소 장애] path={}, error={}", sanitize(request.getRequestURI()),
                    e.getClass().getSimpleName());
            writeUnavailable(response);
            return;
        } catch (RuntimeException e) {
            // 예기치 못한 오류: fail-closed. authenticate 는 원문 키를 예외 메시지에 넣지 않으므로 스택트레이스를 남긴다.
            log.error("[MCP 키 인증 처리 오류] path={}", sanitize(request.getRequestURI()), e);
            writeUnavailable(response);
            return;
        }

        touch(principal, ip);
        request.setAttribute(PRINCIPAL_ATTR, principal);
        chain.doFilter(request, response);
    }

    private void rejectInvalidKey(HttpServletRequest request, HttpServletResponse response,
                                  String ip, String rawKey, String prefix) throws IOException {
        failuresByIp.tryAcquire(ip);
        if (prefix != null) {
            failuresByPrefix.tryAcquire(prefix);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reason", rawKey == null ? "MISSING_KEY" : "INVALID_KEY");
        detail.put("keyPrefix", prefix);
        audit(request, AUDIT_AUTH_FAILED, ip + "|" + prefix, prefix == null ? ip : "dmk_" + prefix,
                ANONYMOUS_OPERATOR, detail, ip, 401);
        writeError(response, 401, "MCP_KEY_INVALID", "MCP 키가 없거나 유효하지 않습니다.");
    }

    private void auditDenied(HttpServletRequest request, String ip, DelegatedPrincipal principal,
                             DelegatedAccessDeniedException e) {
        String keyId = String.valueOf(principal.credentialId());
        audit(request, AUDIT_ACCESS_DENIED, keyId, keyId, operatorOf(principal),
                Map.of("reason", e.getCode()), ip, e.getStatus());
    }

    /** throttleKey 마다 1분에 1건만 남긴다. 필터는 업무 트랜잭션 밖에서 실행되므로 logWithContext 가 독립된 트랜잭션으로 커밋된다. 실패해도 거부는 유지한다. */
    private void audit(HttpServletRequest request, String action, String throttleKey, String targetId,
                       String operator, Map<String, Object> detail, String ip, int status) {
        try {
            if (!auditThrottle.shouldAudit(action, throttleKey)) {
                return;
            }
            auditLogService.logWithContext(action, "McpKey", targetId, operator, JSON.writeValueAsString(detail),
                    truncate(ip, CLIENT_IP_LEN), truncate(request.getHeader("User-Agent"), LONG_TEXT_LEN), null,
                    truncate(request.getMethod(), METHOD_LEN), truncate(request.getRequestURI(), LONG_TEXT_LEN),
                    status, null, null);
        } catch (IOException | RuntimeException e) {
            log.error("[감사 로그 실패] {}: {}", action, e.getClass().getSimpleName());
        }
    }

    /** "사용자명 (MCP 키 dmk_xxxxxxxx)". 길면 키 표시를 남기고 사용자명을 자른다. */
    private static String operatorOf(DelegatedPrincipal p) {
        String suffix = " (MCP 키 " + p.credentialLabel() + ")";
        return truncate(String.valueOf(p.username()), OPERATOR_LEN - suffix.length()) + suffix;
    }

    private void touch(DelegatedPrincipal principal, String ip) {
        try {
            keyService.touch(principal.credentialId(), truncate(ip, CLIENT_IP_LEN), clock.instant());
        } catch (RuntimeException e) {
            log.warn("[MCP 키 사용 기록 실패] key={}, error={}", principal.credentialLabel(),
                    e.getClass().getSimpleName());
        }
    }

    private static String extractKey(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        String token = auth.substring(BEARER.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private static String prefixOf(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        Matcher m = PREFIX.matcher(rawKey);
        return m.find() ? m.group(1) : null;
    }

    private static String sanitize(String s) {
        return s == null ? null : s.replaceAll("[\\r\\n]", "_");
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static void writeRateLimited(HttpServletResponse response) throws IOException {
        writeError(response, 429, "MCP_KEY_RATE_LIMITED", "요청이 너무 많습니다. 1분 뒤 다시 시도하세요.");
    }

    private static void writeUnavailable(HttpServletResponse response) throws IOException {
        writeError(response, 503, "MCP_KEY_UNAVAILABLE", "MCP 키를 확인할 수 없습니다. 잠시 뒤 다시 시도하세요.");
    }

    private static void writeError(HttpServletResponse response, int status, String error, String message)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("error", error);
        body.put("message", message);
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(JSON.writeValueAsBytes(body));
    }
}
