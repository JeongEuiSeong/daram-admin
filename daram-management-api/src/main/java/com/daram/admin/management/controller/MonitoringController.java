package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ApiCallPayloadEntity;
import com.daram.admin.management.domain.ApiCallRecordEntity;
import com.daram.admin.management.repository.ApiCallPayloadRepository;
import com.daram.admin.management.repository.ApiCallRecordRepository;
import com.daram.admin.management.security.project.ApiCallRecordProjectKeyResolver;
import com.daram.admin.management.security.project.ProjectScoped;
import com.daram.admin.management.security.SessionUsers;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/monitoring")
@RequiredArgsConstructor
public class MonitoringController {

    private final ApiCallRecordRepository recordRepository;
    private final ApiCallPayloadRepository payloadRepository;
    private final AuditLogService auditLogService;

    @GetMapping("/summary")
    public ResponseEntity<MonitoringSummaryResponse> getSummary(
            @RequestParam("projectKey") String projectKey,
            @RequestParam("envType") EnvironmentType envType) {
        long total = recordRepository.countByProjectKeyAndEnvType(projectKey, envType);
        long failures = recordRepository.countByProjectKeyAndEnvTypeAndIsSuccessFalse(projectKey, envType);
        long successes = total - failures;
        double successRate = total > 0 ? ((double) successes / total) * 100.0 : 100.0;

        return ResponseEntity.ok(new MonitoringSummaryResponse(total, successes, failures, successRate));
    }

    @GetMapping("/records")
    public ResponseEntity<Page<ApiCallRecordEntity>> listRecords(
            @RequestParam("projectKey") String projectKey,
            @RequestParam("envType") EnvironmentType envType,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        Page<ApiCallRecordEntity> records = recordRepository
                .findByProjectKeyAndEnvTypeOrderByCreatedAtDesc(projectKey, envType, PageRequest.of(page, size));
        return ResponseEntity.ok(records);
    }

    /**
     * PRD 11.4 & 13.3: 상세 Body 조회 시 감사 로그 기록 필수
     */
    @ProjectScoped(resolver = ApiCallRecordProjectKeyResolver.class)
    @GetMapping("/records/{recordId}/payload")
    public ResponseEntity<ApiCallPayloadEntity> getPayload(
            @PathVariable("recordId") Long recordId,
            HttpServletRequest request) {
        String operator = SessionUsers.currentUsername(request);
        return payloadRepository.findByRecordId(recordId)
                .map(payload -> {
                    auditLogService.log("VIEW_PAYLOAD", "ApiCallPayload", String.valueOf(recordId), operator, "Viewed request/response payload");
                    return ResponseEntity.ok(payload);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    public record MonitoringSummaryResponse(
            long totalCalls, long successCalls, long failureCalls, double successRate
    ) {}
}
