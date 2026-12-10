package com.daram.admin.management.sdkauth;

import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.controller.BatchSyncController;
import com.daram.admin.management.controller.RuntimeSyncController;
import com.daram.admin.management.controller.TelemetryIngestionController;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SDK 컨트롤러 한정: 범위 불일치를 403 SDK_SCOPE_MISMATCH 로 매핑하고 감사 로그(출처당 1분 1건)를 남긴다.
 * assignableTypes 로 한정하므로 관리 API 의 오류 처리는 바뀌지 않는다.
 */
@RestControllerAdvice(assignableTypes = {
        RuntimeSyncController.class, BatchSyncController.class, TelemetryIngestionController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class SdkScopeExceptionHandler {

    static final String AUDIT_SCOPE_MISMATCH = "SDK_SCOPE_MISMATCH";

    private final AuditLogService auditLogService;
    private final SdkAuthAuditThrottle auditThrottle;

    public SdkScopeExceptionHandler(AuditLogService auditLogService, SdkAuthAuditThrottle auditThrottle) {
        this.auditLogService = auditLogService;
        this.auditThrottle = auditThrottle;
    }

    @ExceptionHandler(SdkScopeMismatchException.class)
    public ResponseEntity<Map<String, String>> handle(SdkScopeMismatchException e, HttpServletRequest request) {
        audit(e, request);
        Map<String, String> body = new LinkedHashMap<>();
        body.put("code", AUDIT_SCOPE_MISMATCH);
        body.put("message", "SDK client key is not allowed for the requested project/environment");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }

    private void audit(SdkScopeMismatchException e, HttpServletRequest request) {
        SdkPrincipal p = SdkClientAuthFilter.principal(request).orElse(null);
        String remote = String.valueOf(request.getRemoteAddr());
        String operator = p != null ? "sdk:" + p.clientName() : SdkClientAuthFilter.ANONYMOUS_OPERATOR;
        String source = p != null ? "client:" + p.clientId() : remote;
        if (!auditThrottle.shouldAudit(AUDIT_SCOPE_MISMATCH, source)) {
            return;
        }
        try {
            // detail 에는 고정 reason 코드와 서버가 가진 principal 값만 넣는다(요청 값·원문 키 미포함).
            String detail = p == null
                    ? "{\"reason\":\"" + e.getReason() + "\"}"
                    : "{\"reason\":\"" + e.getReason() + "\",\"clientId\":" + p.clientId()
                    + ",\"projectKey\":\"" + p.projectKey() + "\",\"envType\":\"" + p.envType() + "\"}";
            auditLogService.logWithContext(AUDIT_SCOPE_MISMATCH, "SdkClient",
                    p != null ? String.valueOf(p.clientId()) : remote, operator, detail,
                    remote, request.getHeader("User-Agent"), null,
                    request.getMethod(), request.getRequestURI(), 403, null, null);
        } catch (RuntimeException ex) {
            log.error("[감사 로그 실패] SDK_SCOPE_MISMATCH: {}", ex.getClass().getSimpleName());
        }
    }
}
