package com.daram.admin.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 관리 서버가 꺼져 있는 상태. 닫힌 포트를 가리킨다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ManagementApiDownTest {

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void managementApi(DynamicPropertyRegistry registry) {
        FakeManagementApi stopped = new FakeManagementApi();
        stopped.close();
        registry.add("daram.management-api.base-url", stopped::baseUrl);
    }

    @Test
    @DisplayName("관리 서버가 꺼져 있으면 읽을 수 있는 문장을 돌려주고, 상태 확인은 그대로 정상이다")
    void managementApiDownGivesReadableError() throws Exception {
        McpHttp mcp = new McpHttp(port);

        JsonNode result = mcp.callTool("get_batch_summary", Map.of("projectKey", "ysg", "envType", "PROD"),
                "Authorization", "Bearer dmk_test");

        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(result.at("/content/0/text").asText())
                .isEqualTo("관리 서버에 연결할 수 없습니다. 잠시 뒤 다시 시도하세요.");
        assertThat(result.toString()).doesNotContain("Exception", "dmk_test");
        assertThat(mcp.get("/actuator/health/liveness").statusCode()).isEqualTo(200);
        assertThat(mcp.get("/actuator/health/readiness").statusCode()).isEqualTo(200);
    }
}
