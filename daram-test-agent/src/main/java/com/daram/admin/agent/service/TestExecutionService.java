package com.daram.admin.agent.service;

import com.daram.admin.agent.service.ConnectivityDiagnosticService.DiagnosticResult;
import com.daram.admin.common.util.MaskingUtil;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class TestExecutionService {

    private final ConnectivityDiagnosticService diagnosticService;

    public TestExecutionResult runTest(TestExecutionRequest request) {
        log.info("Test Agent executing request for target: {}", request.getTargetUrl());

        // 1. 사전 네트워크 진단
        DiagnosticResult diagnostic = diagnosticService.diagnose(request.getTargetUrl(), 3000);

        TestExecutionResult.TestExecutionResultBuilder resultBuilder = TestExecutionResult.builder()
                .diagnostic(diagnostic);

        if (!diagnostic.isOverallSuccess()) {
            return resultBuilder
                    .success(false)
                    .errorMessage("Connectivity check failed: " + diagnostic.getErrorMessage())
                    .build();
        }

        // 2. 실제 HTTP API 호출
        long startTime = System.currentTimeMillis();
        try {
            // 허용한 대상이 목록 밖으로 리다이렉트해도 따라가지 않는다
            RestClient restClient = RestClient.builder()
                    .requestFactory(new JdkClientHttpRequestFactory(
                            HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()))
                    .build();
            RestClient.RequestBodySpec spec = restClient
                    .method(HttpMethod.valueOf(request.getHttpMethod().toUpperCase()))
                    .uri(URI.create(request.getTargetUrl()));

            if (request.getHeaders() != null) {
                HttpHeaders headers = new HttpHeaders();
                request.getHeaders().forEach(headers::set);
                spec.headers(h -> h.addAll(headers));
            }

            if (request.getRequestBody() != null && !request.getRequestBody().isBlank()) {
                spec.contentType(MediaType.APPLICATION_JSON);
                spec.body(request.getRequestBody());
            }

            ResponseEntity<String> response = spec.retrieve().toEntity(String.class);
            long duration = System.currentTimeMillis() - startTime;

            return resultBuilder
                    .success(true)
                    .statusCode(response.getStatusCode().value())
                    .durationMs(duration)
                    .responseBody(MaskingUtil.maskAll(response.getBody()))
                    .responseHeaders(response.getHeaders().toSingleValueMap())
                    .build();

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            log.warn("Test execution call failed: {}", e.getMessage());
            return resultBuilder
                    .success(false)
                    .durationMs(duration)
                    .errorMessage(e.getMessage())
                    .build();
        }
    }

    @Data
    public static class TestExecutionRequest {
        private String jobId;
        private String projectKey;
        private String targetUrl;
        private String httpMethod;
        private Map<String, String> headers;
        private String requestBody;
    }

    @Data
    @Builder
    public static class TestExecutionResult {
        private boolean success;
        private Integer statusCode;
        private long durationMs;
        private String responseBody;
        private Map<String, String> responseHeaders;
        private String errorMessage;
        private DiagnosticResult diagnostic;
    }
}
