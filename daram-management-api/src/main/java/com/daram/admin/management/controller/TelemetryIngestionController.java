package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.util.MaskingUtil;
import com.daram.admin.management.domain.ApiCallPayloadEntity;
import com.daram.admin.management.domain.ApiCallRecordEntity;
import com.daram.admin.management.repository.ApiCallPayloadRepository;
import com.daram.admin.management.repository.ApiCallRecordRepository;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/telemetry")
@RequiredArgsConstructor
@Slf4j
public class TelemetryIngestionController {

    private final ApiCallRecordRepository recordRepository;
    private final ApiCallPayloadRepository payloadRepository;

    @PostMapping("/ingest")
    public ResponseEntity<Void> ingestBatch(@RequestBody List<TelemetryItemDto> batch) {
        if (batch == null || batch.isEmpty()) {
            return ResponseEntity.ok().build();
        }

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
