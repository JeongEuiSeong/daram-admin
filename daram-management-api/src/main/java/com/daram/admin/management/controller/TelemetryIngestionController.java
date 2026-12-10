package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.util.MaskingUtil;
import com.daram.admin.management.domain.ApiCallPayloadEntity;
import com.daram.admin.management.domain.ApiCallRecordEntity;
import com.daram.admin.management.repository.ApiCallPayloadRepository;
import com.daram.admin.management.repository.ApiCallRecordRepository;
import com.daram.admin.management.sdkauth.SdkScopeGuard;
import com.daram.admin.management.sdkauth.SdkScopeGuard.Scope;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/telemetry")
@RequiredArgsConstructor
@Slf4j
public class TelemetryIngestionController {

    private final ApiCallRecordRepository recordRepository;
    private final ApiCallPayloadRepository payloadRepository;
    private final SdkScopeGuard scopeGuard;

    @PostMapping("/ingest")
    public ResponseEntity<Void> ingestBatch(@RequestBody List<TelemetryItemDto> batch, HttpServletRequest httpRequest) {
        if (batch == null || batch.isEmpty()) {
            return ResponseEntity.ok().build();
        }
        applyScope(batch, httpRequest);

        for (TelemetryItemDto item : batch) {
            try {
                ApiCallRecordEntity record = ApiCallRecordEntity.builder()
                        .correlationId(item.getCorrelationId())
                        .traceId(item.getTraceId())
                        .projectKey(item.getProjectKey())
                        .envType(item.getEnvType())
                        .systemId(item.getSystemId())
                        .apiId(item.getApiId())
                        .httpMethod(item.getHttpMethod())
                        .endpoint(item.getEndpoint())
                        .statusCode(item.getStatusCode())
                        .responseTimeMs(item.getResponseTimeMs())
                        .isSuccess(item.getIsSuccess())
                        .errorMessage(item.getErrorMessage() != null ? MaskingUtil.maskAll(item.getErrorMessage()) : null)
                        .isTest(item.getIsTest() != null ? item.getIsTest() : false)
                        .build();

                ApiCallRecordEntity saved = recordRepository.save(record);

                // 상세 Body 수집된 경우 민감정보 마스킹 후 저장
                if (item.getRequestBody() != null || item.getResponseBody() != null) {
                    ApiCallPayloadEntity payload = ApiCallPayloadEntity.builder()
                            .recordId(saved.getId())
                            .requestHeadersJson(MaskingUtil.maskAll(item.getRequestHeadersJson()))
                            .requestBody(MaskingUtil.maskAll(item.getRequestBody()))
                            .responseHeadersJson(MaskingUtil.maskAll(item.getResponseHeadersJson()))
                            .responseBody(MaskingUtil.maskAll(item.getResponseBody()))
                            .build();
                    payloadRepository.save(payload);
                }
            } catch (Exception e) {
                log.warn("Failed to ingest telemetry item: {}", e.getMessage());
            }
        }

        return ResponseEntity.ok().build();
    }

    /**
     * 저장 전에 배치 전체를 검사한다. 키 인증 요청에서 한 항목이라도 범위가 다르면 SdkScopeMismatchException(403)으로
     * 배치 전체를 거부해 아무것도 저장하지 않는다. null/공백 항목은 principal 값으로 채운다.
     * 키 없는(PERMISSIVE) 요청은 값을 그대로 두고 (project, env) 별로 keyless 집계만 남긴다.
     */
    private void applyScope(List<TelemetryItemDto> batch, HttpServletRequest httpRequest) {
        if (scopeGuard.principal(httpRequest).isPresent()) {
            for (TelemetryItemDto item : batch) {
                if (item == null) {
                    continue;
                }
                Scope scope = scopeGuard.check(httpRequest, item.getProjectKey(), item.getEnvType());
                item.setProjectKey(scope.projectKey());
                item.setEnvType(scope.envType());
            }
            return;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (TelemetryItemDto item : batch) {
            if (item != null && item.getProjectKey() != null && item.getEnvType() != null
                    && seen.add(item.getProjectKey() + "|" + item.getEnvType()) && seen.size() <= 16) {
                scopeGuard.recordKeyless(item.getProjectKey(), item.getEnvType(), null, "telemetry");
            }
        }
    }

    @Data
    public static class TelemetryItemDto {
        private String correlationId;
        private String traceId;
        private String projectKey;
        private EnvironmentType envType;
        private String systemId;
        private String apiId;
        private String httpMethod;
        private String endpoint;
        private Integer statusCode;
        private Long responseTimeMs;
        private Boolean isSuccess;
        private String errorMessage;
        private Boolean isTest;
        private String requestHeadersJson;
        private String requestBody;
        private String responseHeadersJson;
        private String responseBody;
    }
}
