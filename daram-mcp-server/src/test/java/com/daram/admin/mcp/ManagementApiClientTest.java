package com.daram.admin.mcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class ManagementApiClientTest {

    private static final String INVALID_KEY = "MCP 키가 유효하지 않거나 만료·폐기되었습니다. 관리 화면의 내 정보에서 키를 확인하세요.";
    private static final String FORBIDDEN = "이 키로는 해당 프로젝트나 기능에 접근할 수 없습니다.";
    private static final String RATE_LIMITED = "요청이 너무 많습니다. 1분 뒤 다시 시도하세요.";
    private static final String UNREACHABLE = "관리 서버에 연결할 수 없습니다. 잠시 뒤 다시 시도하세요.";
    private static final String SERVER_ERROR = "관리 서버에서 오류가 발생했습니다. 잠시 뒤 다시 시도하세요.";

    private final FakeManagementApi api = new FakeManagementApi();
    private final RequestCredentials cred = new RequestCredentials("dmk_test", "203.0.113.7");
    private final ManagementApiClient client = client(api.baseUrl(), Duration.ofSeconds(5));

    @AfterEach
    void close() {
        api.close();
    }

    private static ManagementApiClient client(String baseUrl, Duration readTimeout) {
        return new ManagementApiClient(new ManagementApiProperties(baseUrl, Duration.ofSeconds(5), readTimeout));
    }

    private static ManagementApiException failure(ManagementApiClient client, RequestCredentials cred) {
        ManagementApiException e = catchThrowableOfType(ManagementApiException.class, () -> client.projects(cred));
        assertThat(e).as("ManagementApiException 이 나야 한다").isNotNull();
        return e;
    }

    @Test
    @DisplayName("키와 요청자 IP를 하나씩만 싣고, 응답 JSON을 그대로 돌려준다")
    void forwardsBearerAndClientIp() {
        String body = "{\"projects\":[{\"name\":\"다람\"}]}";
        api.respond(200, body);

        assertThat(client.projects(cred)).isEqualTo(body);

        FakeManagementApi.Received r = api.onlyRequest();
        assertThat(r.path()).isEqualTo("/api/v1/mcp/projects");
        assertThat(r.authorization()).containsExactly("Bearer dmk_test");
        assertThat(r.forwardedFor()).containsExactly("203.0.113.7");
    }

    @Test
    @DisplayName("+09:00, 한글, 특수 문자가 든 파라미터가 그대로 도착한다")
    void queryParametersArriveIntact() {
        String jobKey = "정산 잡&a=b+c%20{x}#/?";
        client.batchExecutions(cred, "ysg", "PROD", "FAILED", jobKey,
                "2026-12-18T09:00:00+09:00", "2026-12-19T09:00:00+09:00", "200");

        FakeManagementApi.Received r = api.onlyRequest();
        assertThat(r.path()).isEqualTo("/api/v1/mcp/batch-executions");
        assertThat(r.query()).isEqualTo(Map.of(
                "projectKey", "ysg", "envType", "PROD", "status", "FAILED", "jobKey", jobKey,
                "from", "2026-12-18T09:00:00+09:00", "to", "2026-12-19T09:00:00+09:00", "limit", "200"));
    }

    @Test
    @DisplayName("주지 않은 선택 파라미터는 보내지 않는다")
    void absentParametersAreOmitted() {
        client.batchSummary(cred, "ysg", "PROD", null, null);

        FakeManagementApi.Received r = api.onlyRequest();
        assertThat(r.path()).isEqualTo("/api/v1/mcp/batch-summary");
        assertThat(r.query()).isEqualTo(Map.of("projectKey", "ysg", "envType", "PROD"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "401|" + INVALID_KEY,
            "403|" + FORBIDDEN,
            "429|" + RATE_LIMITED,
            "404|" + SERVER_ERROR,
            "500|" + SERVER_ERROR,
            "503|" + SERVER_ERROR})
    @DisplayName("상태 코드를 정해진 문장으로 바꾼다")
    void statusesTranslated(int status, String expected) {
        api.respond(status, "{\"status\":" + status + ",\"error\":\"X\",\"message\":\"내부 상세\"}");

        assertThat(failure(client, cred).getUserMessage()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "ACCOUNT_LOCKED|계정이 잠겨 있거나 사용할 수 없는 상태입니다. 최고 관리자에게 문의하세요.",
            "ACCOUNT_DORMANT|90일 넘게 로그인하지 않아 계정이 휴면 상태입니다. 최고 관리자에게 문의하세요.",
            "PASSWORD_CHANGE_REQUIRED|임시 비밀번호를 사용 중입니다. 관리 화면에 로그인해 비밀번호를 바꾼 뒤 다시 시도하세요."})
    @DisplayName("키는 맞지만 계정 상태로 거부된 401은 상태별 문장이 된다")
    void accountStateTranslated(String code, String expected) {
        api.respond(401, "{\"status\":401,\"error\":\"" + code + "\",\"message\":\"내부 상세\"}");

        assertThat(failure(client, cred).getUserMessage()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>로그인</html>", "", "[]", "\"ACCOUNT_LOCKED\"", "{\"status\":401}",
            "{\"error\":null}", "{\"error\":{\"code\":\"ACCOUNT_LOCKED\"}}", "{\"error\":\"account_locked\"}",
            "{\"error\":\"MCP_KEY_INVALID\",\"message\":\"내부 상세\"}",
            "{\"error\":\"ACCOUNT_NOT_FOUND\",\"message\":\"내부 상세\"}"})
    @DisplayName("그 밖의 401은 본문과 관계없이 키 확인 문장이 된다")
    void otherUnauthorizedIsInvalidKey(String body) {
        api.respond(401, body);

        assertThat(failure(client, cred).getUserMessage()).isEqualTo(INVALID_KEY);
    }

    @Test
    @DisplayName("400은 관리 서버의 message를 그대로 쓴다")
    void badRequestUsesServerMessage() {
        api.respond(400, "{\"status\":400,\"error\":\"INVALID_PARAMETER\",\"message\":\"조회 기간은 최대 7일입니다.\"}");

        assertThat(failure(client, cred).getUserMessage()).isEqualTo("조회 기간은 최대 7일입니다.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>Bad Request</html>", "", "{\"status\":400}", "{\"message\":\" \"}", "[]"})
    @DisplayName("message가 없는 400은 일반 오류 문장이 된다")
    void badRequestWithoutMessage(String body) {
        api.respond(400, body);

        assertThat(failure(client, cred).getUserMessage()).isEqualTo(SERVER_ERROR);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>로그인</html>", "", "\"text\"", "{} <html>"})
    @DisplayName("JSON 객체가 아닌 200 응답은 일반 오류 문장이 된다")
    void nonJsonBodyIsServerError(String body) {
        api.respond(200, body);

        assertThat(failure(client, cred).getUserMessage()).isEqualTo(SERVER_ERROR);
    }

    @Test
    @DisplayName("리다이렉트를 따라가지 않는다(키가 다른 곳으로 가지 않는다)")
    void redirectIsNotFollowed() {
        try (FakeManagementApi other = new FakeManagementApi()) {
            api.respond(exchange -> {
                exchange.getResponseHeaders().set("Location", other.baseUrl() + "/steal");
                exchange.sendResponseHeaders(302, -1);
            });

            assertThat(failure(client, cred).getUserMessage()).isEqualTo(SERVER_ERROR);
            assertThat(other.received()).isEmpty();
        }
    }

    @Test
    @DisplayName("연결이 거부되면 연결 실패 문장이 된다")
    void connectionRefused() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }

        ManagementApiException e = failure(client("http://127.0.0.1:" + port, Duration.ofSeconds(5)), cred);

        assertThat(e.getUserMessage()).isEqualTo(UNREACHABLE);
        assertThat(e.toString()).doesNotContain("dmk_test");
    }

    @Test
    @DisplayName("응답 헤더가 오지 않으면 읽기 타임아웃 뒤 연결 실패 문장이 된다")
    void readTimeoutBeforeHeaders() {
        api.respond(exchange -> sleep());

        assertThat(failure(client(api.baseUrl(), Duration.ofMillis(200)), cred).getUserMessage())
                .isEqualTo(UNREACHABLE);
    }

    @Test
    @DisplayName("본문이 중간에 멈춰도 읽기 타임아웃 뒤 연결 실패 문장이 된다")
    void readTimeoutInBody() {
        api.respond(exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("{\"a\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            sleep();
        });

        assertThat(failure(client(api.baseUrl(), Duration.ofMillis(200)), cred).getUserMessage())
                .isEqualTo(UNREACHABLE);
    }

    @Test
    @DisplayName("자격 정보의 toString에는 키가 없다")
    void credentialsToStringHidesKey() {
        assertThat(cred.toString()).doesNotContain("dmk_test").contains("203.0.113.7");
    }

    private static void sleep() {
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
