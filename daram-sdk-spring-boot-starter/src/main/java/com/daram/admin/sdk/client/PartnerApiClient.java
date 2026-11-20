package com.daram.admin.sdk.client;

import com.daram.admin.common.enums.AuthType;
import com.daram.admin.common.enums.TracingMode;
import com.daram.admin.common.model.ApiDefinitionModel;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.ExternalSystemModel;
import com.daram.admin.sdk.auth.DaramAuthProvider;
import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.resilience.DaramResilienceExecutor;
import com.daram.admin.sdk.telemetry.TelemetryClient;
import com.daram.admin.sdk.telemetry.TelemetryRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class PartnerApiClient {

    private final LocalSnapshotStore snapshotStore;
    private final DaramResilienceExecutor resilienceExecutor;
    private final DaramAuthProvider authProvider;
    private final SdkSecretResolver secretResolver;
    private final TelemetryClient telemetryClient;
    private final ObjectMapper objectMapper;

    /**
     * 간편 호출 메서드 (바디 없음, 응답 타입 지정)
     */
    public <T> T get(String apiId, Map<String, ?> pathVariables, Class<T> responseType) {
        return execute(apiId, pathVariables, null, null, null, responseType);
    }

    /**
     * 간편 호출 메서드 (POST 바디 포함)
     */
    public <T> T post(String apiId, Map<String, ?> pathVariables, Object requestBody, Class<T> responseType) {
        return execute(apiId, pathVariables, null, null, requestBody, responseType);
    }

    /**
     * 커스텀 헤더(예: X-Brand 등)와 Path Variable을 포함한 POST 호출 메서드
     */
    public <T> T post(String apiId, Map<String, ?> pathVariables, Map<String, String> extraHeaders, Object requestBody, Class<T> responseType) {
        return execute(apiId, pathVariables, null, extraHeaders, requestBody, responseType);
    }

    /**
     * 커스텀 헤더(예: X-Brand 등)와 바디만 전달하는 간편 POST 호출 메서드
     */
    public <T> T postWithHeaders(String apiId, Map<String, String> extraHeaders, Object requestBody, Class<T> responseType) {
        return execute(apiId, null, null, extraHeaders, requestBody, responseType);
    }

    /**
     * 커스텀 헤더를 포함한 GET 호출 메서드
     */
    public <T> T get(String apiId, Map<String, ?> pathVariables, Map<String, String> extraHeaders, Class<T> responseType) {
        return execute(apiId, pathVariables, null, extraHeaders, null, responseType);
    }

    /**
     * 종합 API 호출 실행기
     */
    public <T> T execute(
            String apiId,
            Map<String, ?> pathVariables,
            Map<String, ?> queryParams,
            Map<String, String> extraHeaders,
            Object requestBody,
            Class<T> responseType) {

        ConfigurationSnapshot snapshot = snapshotStore.get();
        if (snapshot == null) {
            throw new IllegalStateException("Daram configuration snapshot is not loaded yet.");
        }

        ApiDefinitionModel apiDef = snapshot.findApiDefinition(apiId);
        if (apiDef == null) {
            throw new IllegalArgumentException("API definition not found for apiId: " + apiId);
        }

        if (Boolean.FALSE.equals(apiDef.getEnabled())) {
            throw new IllegalStateException("API is currently disabled: " + apiId);
        }

        ExternalSystemModel system = findParentSystem(snapshot, apiId);
        String baseUrl = system != null ? system.getBaseUrl() : "";
        String fullUrl = assembleUrl(baseUrl, apiDef.getPath(), pathVariables, queryParams);

        // 인증 정보 해석
        AuthType authType = apiDef.getAuthType() != null ? apiDef.getAuthType() : (system != null ? system.getAuthType() : AuthType.NO_AUTH);
        String secretRefId = apiDef.getSecretRefId() != null ? apiDef.getSecretRefId() : (system != null && system.getSecretReference() != null ? system.getSecretReference().getRefId() : null);
        String secretValue = secretRefId != null ? secretResolver.resolve(secretRefId) : null;

        String correlationId = UUID.randomUUID().toString();
        long startTime = System.currentTimeMillis();
        boolean isSuccess = false;
        int statusCode = 0;
        String errorMessage = null;
        T responseBody = null;

        try {
            responseBody = resilienceExecutor.execute(
                    apiId,
                    apiDef.getHttpMethod(),
                    Boolean.TRUE.equals(apiDef.getIsIdempotent()),
                    apiDef.getResilienceConfig(),
                    () -> {
                        RestClient restClient = RestClient.builder().build();
                        RestClient.RequestBodySpec requestSpec = restClient
                                .method(HttpMethod.valueOf(apiDef.getHttpMethod().toUpperCase()))
                                .uri(URI.create(fullUrl))
                                .contentType(MediaType.parseMediaType(apiDef.getContentType()));

                        // 헤더 조립
                        HttpHeaders headers = new HttpHeaders();
                        if (apiDef.getHeaders() != null) {
                            apiDef.getHeaders().forEach(headers::set);
                        }
                        if (extraHeaders != null) {
                            extraHeaders.forEach(headers::set);
                        }
                        // 멱등키 주입
                        if (Boolean.TRUE.equals(apiDef.getIsIdempotent())) {
                            headers.set(apiDef.getIdempotencyHeaderName(), correlationId);
                        }
                        // 인증 주입
                        authProvider.applyAuth(headers, authType, secretValue, null);

                        requestSpec.headers(h -> h.addAll(headers));

                        if (requestBody != null) {
                            requestSpec.body(requestBody);
                        }

                        if (responseType == Void.class) {
                            requestSpec.retrieve().toBodilessEntity();
                            return null;
                        } else {
                            ResponseEntity<T> entity = requestSpec.retrieve().toEntity(responseType);
                            return entity.getBody();
                        }
                    }
            );

            isSuccess = true;
            statusCode = 200;
            return responseBody;

        } catch (Exception e) {
            errorMessage = e.getMessage();
            statusCode = 500;
            throw e;
        } finally {
            long duration = System.currentTimeMillis() - startTime;
            recordTelemetry(correlationId, system != null ? system.getSystemId() : "UNKNOWN",
                    apiDef, fullUrl, statusCode, duration, isSuccess, errorMessage, requestBody, responseBody);
        }
    }

    private String assembleUrl(String baseUrl, String path, Map<String, ?> pathVariables, Map<String, ?> queryParams) {
        String resolvedPath = path;
        if (pathVariables != null) {
            for (Map.Entry<String, ?> entry : pathVariables.entrySet()) {
                resolvedPath = resolvedPath.replace("{" + entry.getKey() + "}", String.valueOf(entry.getValue()));
            }
        }
        StringBuilder urlBuilder = new StringBuilder(baseUrl).append(resolvedPath);
        if (queryParams != null && !queryParams.isEmpty()) {
            urlBuilder.append("?");
            queryParams.forEach((k, v) -> urlBuilder.append(k).append("=").append(v).append("&"));
            urlBuilder.deleteCharAt(urlBuilder.length() - 1);
        }
        return urlBuilder.toString();
    }

    private ExternalSystemModel findParentSystem(ConfigurationSnapshot snapshot, String apiId) {
        if (snapshot.getExternalSystems() == null) return null;
        for (ExternalSystemModel system : snapshot.getExternalSystems()) {
            if (system.getApiGroups() != null) {
                for (var group : system.getApiGroups()) {
                    if (group.getApis() != null) {
                        for (var api : group.getApis()) {
                            if (apiId.equals(api.getApiId())) {
                                return system;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private void recordTelemetry(
            String correlationId, String systemId, ApiDefinitionModel apiDef, String endpoint,
            int statusCode, long duration, boolean isSuccess, String errorMessage, Object reqBody, Object resBody) {

        TracingMode mode = apiDef.getTracingMode() != null ? apiDef.getTracingMode() : TracingMode.OFF;
        boolean captureBody = mode == TracingMode.ALL || (mode == TracingMode.ERROR_ONLY && !isSuccess);

        String reqBodyStr = null;
        String resBodyStr = null;
        if (captureBody) {
            try {
                if (reqBody != null) reqBodyStr = objectMapper.writeValueAsString(reqBody);
                if (resBody != null) resBodyStr = objectMapper.writeValueAsString(resBody);
            } catch (Exception ignored) {}
        }

        TelemetryRecord record = TelemetryRecord.builder()
                .correlationId(correlationId)
                .systemId(systemId)
                .apiId(apiDef.getApiId())
                .httpMethod(apiDef.getHttpMethod())
                .endpoint(endpoint)
                .statusCode(statusCode)
                .responseTimeMs(duration)
                .isSuccess(isSuccess)
                .errorMessage(errorMessage)
                .requestBody(reqBodyStr)
                .responseBody(resBodyStr)
                .build();

        telemetryClient.recordCall(record);
    }
}
