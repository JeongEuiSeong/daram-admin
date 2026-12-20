package com.daram.admin.management.controller;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.dto.McpReportDto;
import com.daram.admin.management.mcpkey.ClientIpResolver;
import com.daram.admin.management.mcpkey.McpAuditRecorder;
import com.daram.admin.management.mcpkey.McpKeyAuthFilter;
import com.daram.admin.management.security.delegation.DelegatedAccessDeniedException;
import com.daram.admin.management.security.delegation.DelegatedAccessService;
import com.daram.admin.management.security.delegation.DelegatedPrincipal;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.service.McpReportService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * MCP 키 전용 읽기 조회 API. /api/v1/mcp/** 는 RBAC 인터셉터가 세션을 보지 않으므로(키는 McpKeyAuthFilter 가 인증한다)
 * projectKey 를 받는 모든 엔드포인트는 데이터를 읽기 전에 반드시 {@link #authorize}를 거친다.
 * 세션으로는 절대 대체하지 않는다: 필터가 심은 주체가 없으면 401 이다.
 * 이 컨트롤러의 예외 응답({status, error, message})은 아래 핸들러가 맡으며 다른 컨트롤러에는 영향이 없다.
 */
@RestController
@RequestMapping("/api/v1/mcp")
@RequiredArgsConstructor
public class McpReportController {

    static final Duration DEFAULT_WINDOW = Duration.ofHours(24);
    static final Duration MAX_WINDOW = Duration.ofDays(7);
    /** 시계 오차 허용. 이보다 먼 미래의 to 는 거부한다. */
    static final Duration FUTURE_SKEW = Duration.ofMinutes(5);
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;
    static final int MAX_KEY_LEN = 128;
    /** 이보다 이른 시각은 계산 전에 거부한다(Instant 범위를 벗어나는 연산 방지). */
    static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");

    private final McpReportService reportService;
    private final DelegatedAccessService delegatedAccessService;
    private final McpAuditRecorder auditRecorder;
    private final ClientIpResolver clientIpResolver;
    private final Clock clock;

    @GetMapping("/projects")
    @ProjectAgnostic
    public McpReportDto.ProjectsResponse projects(HttpServletRequest request) {
        DelegatedPrincipal principal = principal(request);
        Set<String> accessible = delegatedAccessService.accessibleProjects(principal);
        return reportService.projects(principal.credentialId(), accessible);
    }

    @GetMapping("/batch-summary")
    public McpReportDto.SummaryResponse batchSummary(
            @RequestParam(name = "projectKey", required = false) String projectKey,
            @RequestParam(name = "envType", required = false) String envType,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            HttpServletRequest request) {
        DelegatedPrincipal principal = principal(request);
        requireKey("projectKey", projectKey);
        authorize(request, principal, projectKey);
        EnvironmentType env = parseEnv(envType);
        Instant[] window = parseWindow(from, to);
        return reportService.summary(projectKey, env, window[0], window[1]);
    }

    @GetMapping("/batch-executions")
    public McpReportDto.ExecutionsResponse batchExecutions(
            @RequestParam(name = "projectKey", required = false) String projectKey,
            @RequestParam(name = "envType", required = false) String envType,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "jobKey", required = false) String jobKey,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "limit", required = false) String limit,
            HttpServletRequest request) {
        DelegatedPrincipal principal = principal(request);
        requireKey("projectKey", projectKey);
        authorize(request, principal, projectKey);
        EnvironmentType env = parseEnv(envType);
        BatchExecutionStatus st = parseStatus(status);
        Instant[] window = parseWindow(from, to);
        int max = parseLimit(limit);
        String job = jobKey == null || jobKey.isBlank() ? null : requireKey("jobKey", jobKey);
        return reportService.executions(projectKey, env, st, job, window[0], window[1], max);
    }

    /** 필터가 심은 주체만 인정한다. 없으면(필터가 빠졌거나 경로가 어긋나면) 세션이 있어도 거부한다. */
    private static DelegatedPrincipal principal(HttpServletRequest request) {
        return McpKeyAuthFilter.principal(request).orElseThrow(() -> new DelegatedAccessDeniedException(
                401, "MCP_KEY_INVALID", "MCP 키가 없거나 유효하지 않습니다."));
    }

    /** 프로젝트 접근 검사. 거부는 감사로 남긴다(독립 트랜잭션이라 요청이 실패해도 남는다). */
    private void authorize(HttpServletRequest request, DelegatedPrincipal principal, String projectKey) {
        try {
            delegatedAccessService.requireProject(principal, projectKey);
        } catch (DelegatedAccessDeniedException e) {
            auditRecorder.accessDenied(request, clientIpResolver.resolve(request), principal,
                    e.getCode(), e.getStatus(), projectKey);
            throw e;
        }
    }

    private static void requireText(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidParameterException(name + " 파라미터가 필요합니다.");
        }
    }

    /** 키 문자열: 제어 문자(PostgreSQL 이 0x00 을 거부한다)나 128자 초과는 질의 전에 400. */
    private static String requireKey(String name, String value) {
        requireText(name, value);
        if (value.length() > MAX_KEY_LEN || value.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            throw new InvalidParameterException(name + " 값이 올바르지 않습니다. 제어 문자 없이 "
                    + MAX_KEY_LEN + "자 이하여야 합니다.");
        }
        return value;
    }

    private static EnvironmentType parseEnv(String value) {
        requireText("envType", value);
        try {
            return EnvironmentType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidParameterException("envType 값이 올바르지 않습니다. 사용 가능: "
                    + Arrays.toString(EnvironmentType.values()));
        }
    }

    private static BatchExecutionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return BatchExecutionStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidParameterException("status 값이 올바르지 않습니다. 사용 가능: "
                    + Arrays.toString(BatchExecutionStatus.values()));
        }
    }

    private static int parseLimit(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_LIMIT;
        }
        int limit;
        try {
            limit = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new InvalidParameterException("limit 은 숫자여야 합니다.");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new InvalidParameterException("limit 은 1~" + MAX_LIMIT + " 사이여야 합니다.");
        }
        return limit;
    }

    /** [from, to). to 기본은 지금, from 기본은 to - 24시간. */
    private Instant[] parseWindow(String fromText, String toText) {
        Instant now = clock.instant();
        Instant to = toText == null || toText.isBlank() ? now : parseInstant("to", toText);
        Instant from = fromText == null || fromText.isBlank() ? to.minus(DEFAULT_WINDOW) : parseInstant("from", fromText);
        if (to.isAfter(now.plus(FUTURE_SKEW))) {
            throw new InvalidParameterException("to 는 미래 시각일 수 없습니다.");
        }
        if (from.isAfter(to)) {
            throw new InvalidParameterException("from 은 to 보다 늦을 수 없습니다.");
        }
        if (Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
            throw new InvalidParameterException("조회 기간은 최대 7일입니다.");
        }
        return new Instant[]{from, to};
    }

    /** 2026-12-18T00:00:00Z 와 2026-12-18T09:00:00+09:00 형식을 받는다. */
    private static Instant parseInstant(String name, String value) {
        String text = value.trim();
        Instant parsed;
        try {
            parsed = Instant.parse(text);
        } catch (DateTimeParseException ignored) {
            // 오프셋 표기는 아래에서 다시 시도한다.
            try {
                parsed = OffsetDateTime.parse(text).toInstant();
            } catch (DateTimeParseException | ArithmeticException e) {
                throw new InvalidParameterException(name
                        + " 형식이 올바르지 않습니다. 예: 2026-12-18T00:00:00Z 또는 2026-12-18T09:00:00+09:00");
            }
        }
        if (parsed.isBefore(EARLIEST)) {
            throw new InvalidParameterException(name + " 는 2000-01-01T00:00:00Z 이후여야 합니다.");
        }
        return parsed;
    }

    @ExceptionHandler(DelegatedAccessDeniedException.class)
    ResponseEntity<Map<String, Object>> onDenied(DelegatedAccessDeniedException e) {
        return error(e.getStatus(), e.getCode(), e.getMessage());
    }

    @ExceptionHandler(InvalidParameterException.class)
    ResponseEntity<Map<String, Object>> onInvalid(InvalidParameterException e) {
        return error(400, "INVALID_PARAMETER", e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("error", error);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }

    /** 파라미터 오류. 메시지는 호출자에게 그대로 보여도 되는 한국어 문장이다. */
    static class InvalidParameterException extends RuntimeException {
        InvalidParameterException(String message) {
            super(message);
        }
    }
}
