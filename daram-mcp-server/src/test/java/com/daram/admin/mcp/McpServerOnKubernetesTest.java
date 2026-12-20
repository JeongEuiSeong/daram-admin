package com.daram.admin.mcp;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 운영 프로필. 쿠버네티스에서 Boot 는 전달 헤더 해석을 기본으로 켜므로, 그 상태에서도 remoteAddr 가 실제 상대인지 본다. */
@ActiveProfiles("k8s")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.main.cloud-platform=kubernetes")
class McpServerOnKubernetesTest {

    private static final FakeManagementApi API = new FakeManagementApi();
    private static final Map<String, Object> ARGS = Map.of("projectKey", "ysg", "envType", "PROD");

    @LocalServerPort
    int port;

    private McpHttp mcp;

    @DynamicPropertySource
    static void managementApi(DynamicPropertyRegistry registry) {
        registry.add("daram.management-api.base-url", API::baseUrl);
    }

    @BeforeEach
    void setUp() {
        mcp = new McpHttp(port);
    }

    @AfterAll
    static void closeApi() {
        API.close();
    }

    @Test
    @DisplayName("신뢰 대역 밖에서 온 CF-Connecting-IP와 X-Forwarded-For는 무시하고 실제 상대 주소 하나만 보낸다")
    void untrustedPeerCannotChooseItsIp() throws Exception {
        API.reset();
        mcp.callTool("get_batch_summary", ARGS, "Authorization", "Bearer dmk_test",
                "CF-Connecting-IP", "203.0.113.7", "X-Forwarded-For", "198.51.100.9");

        assertThat(API.onlyRequest().forwardedFor()).containsExactly("127.0.0.1");
    }

    @Test
    @DisplayName("키 없이 상태 확인이 되고, health 말고는 열려 있지 않다")
    void onlyHealthIsExposed() throws Exception {
        for (String path : new String[]{"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"}) {
            HttpResponse<String> response = mcp.get(path);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            assertThat(response.body()).contains("\"UP\"");
        }
        for (String path : new String[]{"/actuator/env", "/actuator/metrics", "/actuator/info", "/actuator/beans"}) {
            assertThat(mcp.get(path).statusCode()).as(path).isEqualTo(404);
        }
    }
}
