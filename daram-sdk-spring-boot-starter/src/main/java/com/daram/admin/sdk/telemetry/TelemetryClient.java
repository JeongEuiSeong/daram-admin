package com.daram.admin.sdk.telemetry;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.sdk.config.DaramSdkProperties;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Daram SDK 텔레메트리 클라이언트
 * - 개발자는 이 클라이언트를 통해 호출 이력을 기록합니다.
 * - 하부 채널(HTTP vs Kafka)과 Graceful Shutdown은 TelemetryPublisher 구현체가 자동으로 처리합니다.
 */
@Component
@Slf4j
public class TelemetryClient {

    private final TelemetryPublisher publisher;
    private final DaramSdkProperties properties;

    public TelemetryClient(TelemetryPublisher publisher, DaramSdkProperties properties) {
        this.publisher = publisher;
        this.properties = properties;
    }

    public void recordCall(com.daram.admin.sdk.telemetry.TelemetryRecord record) {
        if (record == null) return;
        if (record.getProjectKey() == null) {
            record.setProjectKey(properties.getProjectKey());
        }
        if (record.getEnvType() == null) {
            record.setEnvType(properties.getEnvType());
        }
        publisher.publish(record);
    }

    /**
     * 기존 코드와의 하위 호환성을 위한 정적 이너 클래스 정의
     */
    @Data
    @NoArgsConstructor
    @EqualsAndHashCode(callSuper = true)
    public static class TelemetryRecord extends com.daram.admin.sdk.telemetry.TelemetryRecord {
        @Builder(builderMethodName = "telemetryBuilder")
        public TelemetryRecord(String correlationId, String traceId, String projectKey, EnvironmentType envType,
                               String systemId, String apiId, String httpMethod, String endpoint,
                               Integer statusCode, Long responseTimeMs, Boolean isSuccess, String errorMessage,
                               Boolean isTest, String requestHeadersJson, String requestBody,
                               String responseHeadersJson, String responseBody) {
            super(correlationId, traceId, projectKey, envType, systemId, apiId, httpMethod, endpoint,
                    statusCode, responseTimeMs, isSuccess, errorMessage, isTest,
                    requestHeadersJson, requestBody, responseHeadersJson, responseBody);
        }
    }
}
