package com.daram.admin.sdk.telemetry;

import com.daram.admin.common.enums.EnvironmentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TelemetryRecord implements Serializable {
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
