package com.daram.admin.management.mcpkey;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.sdkauth.SdkAuthAuditThrottle;
import com.daram.admin.management.security.delegation.DelegatedPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 키 감사 기록. 인증 필터와 조회 컨트롤러가 같은 형식·같은 제한으로 남기도록 한곳에 둔다.
 * 원문 키는 받지도 남기지도 않는다(prefix 와 키 id 만).
 */
@Slf4j
@Component
public class McpAuditRecorder {

    static final String AUTH_FAILED = "MCP_KEY_AUTH_FAILED";
    static final String ACCESS_DENIED = "MCP_KEY_ACCESS_DENIED";

    /** audit_logs 컬럼 길이. 넘치면 저장이 실패해 감사가 빠지므로 잘라서 넣는다. */
    private static final int OPERATOR_LEN = 64;
    private static final int CLIENT_IP_LEN = 64;
    private static final int METHOD_LEN = 16;
    private static final int LONG_TEXT_LEN = 512;
    private static final int DETAIL_VALUE_LEN = 64;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AuditLogService auditLogService;
    private final SdkAuthAuditThrottle auditThrottle;

    public McpAuditRecorder(AuditLogService auditLogService, SdkAuthAuditThrottle auditThrottle) {
        this.auditLogService = auditLogService;
        this.auditThrottle = auditThrottle;
    }

    /**
     * 키 주인에게 권한이 없어 거부한 사실을 남긴다. 키마다 1분에 1건.
     * 호출자는 업무 트랜잭션 밖이어야 한다(logWithContext 가 독립된 트랜잭션으로 커밋되므로 요청이 실패해도 남는다).
     *
     * @param projectKey 거부된 프로젝트. 없으면 null. 사용자가 보낸 값이라 잘라서 넣는다.
     */
    public void accessDenied(HttpServletRequest request, String ip, DelegatedPrincipal principal,
                             String reason, int status, String projectKey) {
        String keyId = String.valueOf(principal.credentialId());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reason", reason);
        if (projectKey != null) {
            detail.put("projectKey", truncate(projectKey, DETAIL_VALUE_LEN));
        }
        record(request, ACCESS_DENIED, keyId, keyId, operatorOf(principal), detail, ip, status);
    }

    /** throttleKey 마다 1분에 1건만 남긴다. 실패해도 거부는 유지한다. */
    void record(HttpServletRequest request, String action, String throttleKey, String targetId,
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
    static String operatorOf(DelegatedPrincipal p) {
        String suffix = " (MCP 키 " + p.credentialLabel() + ")";
        return truncate(String.valueOf(p.username()), OPERATOR_LEN - suffix.length()) + suffix;
    }

    static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
