package com.daram.admin.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 관리 서버의 MCP 조회 API 호출. 호출자의 키를 그대로 전달하고 응답 JSON 을 그대로 돌려준다.
 * 권한과 파라미터는 관리 서버가 판단하며, 실패는 모두 {@link ManagementApiException}의 사용자 문장이 된다.
 */
@Component
public class ManagementApiClient {

    static final String INVALID_KEY = "MCP 키가 유효하지 않거나 만료·폐기되었습니다. 관리 화면의 내 정보에서 키를 확인하세요.";
    static final String ACCOUNT_LOCKED = "계정이 잠겨 있거나 사용할 수 없는 상태입니다. 최고 관리자에게 문의하세요.";
    static final String ACCOUNT_DORMANT = "90일 넘게 로그인하지 않아 계정이 휴면 상태입니다. 최고 관리자에게 문의하세요.";
    static final String PASSWORD_CHANGE_REQUIRED =
            "임시 비밀번호를 사용 중입니다. 관리 화면에 로그인해 비밀번호를 바꾼 뒤 다시 시도하세요.";
    static final String FORBIDDEN = "이 키로는 해당 프로젝트나 기능에 접근할 수 없습니다.";
    static final String RATE_LIMITED = "요청이 너무 많습니다. 1분 뒤 다시 시도하세요.";
    static final String UNREACHABLE = "관리 서버에 연결할 수 없습니다. 잠시 뒤 다시 시도하세요.";
    static final String SERVER_ERROR = "관리 서버에서 오류가 발생했습니다. 잠시 뒤 다시 시도하세요.";

    private static final Logger log = LoggerFactory.getLogger(ManagementApiClient.class);
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final RestClient restClient;

    public ManagementApiClient(ManagementApiProperties properties) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                // 키가 다른 호스트로 전달되지 않게 리다이렉트를 따라가지 않는다
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder().baseUrl(properties.baseUrl()).requestFactory(factory).build();
    }

    public String projects(RequestCredentials cred) {
        return get(cred, "/api/v1/mcp/projects", Map.of());
    }

    public String batchSummary(RequestCredentials cred, String projectKey, String envType, String from, String to) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("projectKey", projectKey);
        query.put("envType", envType);
        query.put("from", from);
        query.put("to", to);
        return get(cred, "/api/v1/mcp/batch-summary", query);
    }

    public String batchExecutions(RequestCredentials cred, String projectKey, String envType, String status,
                                  String jobKey, String from, String to, String limit) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("projectKey", projectKey);
        query.put("envType", envType);
        query.put("status", status);
        query.put("jobKey", jobKey);
        query.put("from", from);
        query.put("to", to);
        query.put("limit", limit);
        return get(cred, "/api/v1/mcp/batch-executions", query);
    }

    /** 값이 null 인 파라미터는 보내지 않는다. */
    private String get(RequestCredentials cred, String path, Map<String, String> query) {
        try {
            return restClient.get()
                    .uri(uri -> {
                        uri.path(path);
                        // 값을 템플릿 변수로 넣어야 +, &, 한글이 모두 인코딩된다
                        query.forEach((name, value) -> {
                            if (value != null) {
                                uri.queryParam(name, "{" + name + "}");
                            }
                        });
                        return uri.build(query);
                    })
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + cred.key())
                    .header("X-Forwarded-For", cred.clientIp())
                    .exchange((request, response) -> read(path, response));
        } catch (ResourceAccessException e) {
            // 예외 메시지에는 주소와 파라미터가 들어 있어 종류만 남긴다
            log.warn("[관리 서버 연결 실패] path={}, error={}", path,
                    e.getMostSpecificCause().getClass().getSimpleName());
            throw new ManagementApiException(UNREACHABLE);
        }
    }

    private static String read(String path, ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        switch (status) {
            case 401 -> throw new ManagementApiException(unauthorizedMessage(parse(body(response))));
            case 403 -> throw new ManagementApiException(FORBIDDEN);
            case 429 -> throw new ManagementApiException(RATE_LIMITED);
            default -> { }
        }
        if (status == 200 || status == 400) {
            String body = body(response);
            JsonNode json = parse(body);
            if (json != null && json.isObject()) {
                if (status == 200) {
                    return body;
                }
                String message = json.path("message").asText();
                if (!message.isBlank()) {
                    throw new ManagementApiException(message);
                }
            }
        }
        log.warn("[관리 서버 응답 이상] path={}, status={}", path, status);
        throw new ManagementApiException(SERVER_ERROR);
    }

    /** 관리 서버의 error 코드 가운데 계정 상태 3개만 구분한다. 관리 서버의 message 는 내보내지 않는다. */
    private static String unauthorizedMessage(JsonNode json) {
        return switch (json == null ? "" : json.path("error").asText()) {
            case "ACCOUNT_LOCKED" -> ACCOUNT_LOCKED;
            case "ACCOUNT_DORMANT" -> ACCOUNT_DORMANT;
            case "PASSWORD_CHANGE_REQUIRED" -> PASSWORD_CHANGE_REQUIRED;
            default -> INVALID_KEY;
        };
    }

    private static String body(ClientHttpResponse response) throws IOException {
        return new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static JsonNode parse(String body) {
        try {
            return JSON.readTree(body);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
