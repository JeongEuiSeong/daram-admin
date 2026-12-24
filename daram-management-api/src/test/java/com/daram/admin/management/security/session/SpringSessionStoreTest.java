package com.daram.admin.management.security.session;

import com.daram.admin.management.support.HttpLoginClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spring Session JDBC 저장소 검증. 테스트 기본 설정은 Spring Session 을 끄므로(MockHttpSession 기반 테스트 보호)
 * 이 클래스만 exclude 를 비워 켠다. 실제 HTTP 와 쿠키로 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.autoconfigure.exclude=")
class SpringSessionStoreTest {

    private static final String FAKE_MCP_KEY = "dmk_AbCdEfGh_0123456789abcdefghijklmnopqrstuv";
    private static final String FAKE_SDK_KEY = "dk_AbCdEfGh_0123456789abcdefghijklmnopqrstuv";
    private static final String SDK_VERSION = "/api/v1/sync/version?projectKey=sample-service&envType=DEV";

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Environment env;

    private HttpLoginClient client;
    private String baseUrl;
    private long auditIdBefore;

    @BeforeEach
    void setUp() {
        client = new HttpLoginClient(jdbc);
        baseUrl = "http://localhost:" + port;
        jdbc.update("DELETE FROM SPRING_SESSION");
        auditIdBefore = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM audit_logs", Long.class);
    }

    @AfterEach
    void tearDown() {
        // 같은 인메모리 DB 를 쓰는 다른(@Transactional) 테스트를 위해 이 테스트가 커밋한 흔적을 지운다.
        jdbc.update("DELETE FROM SPRING_SESSION");
        jdbc.update("DELETE FROM audit_logs WHERE id > ?", auditIdBefore);
        client.resetOtpUse(HttpLoginClient.SEED_ADMIN);
    }

    @Test
    void 로그인하면_세션이_DB에_저장되고_쿠키_속성이_유지된다() {
        HttpLoginClient.LoginResult login = client.loginAdmin(baseUrl);

        String setCookie = HttpLoginClient.sessionSetCookieHeader(login.step2()).orElseThrow();
        assertThat(setCookie).startsWith("DARAM_SESSION_ID=").contains("HttpOnly").contains("SameSite=Lax");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION", Integer.class)).isEqualTo(1);
        Integer maxInactive = jdbc.queryForObject(
                "SELECT MAX_INACTIVE_INTERVAL FROM SPRING_SESSION WHERE SESSION_ID = ?", Integer.class,
                HttpLoginClient.sessionIdOf(login.cookie()));
        assertThat(maxInactive).isEqualTo(900);

        assertThat(client.get(baseUrl, "/api/v1/auth/session", login.cookie()).statusCode()).isEqualTo(200);
    }

    @Test
    void 테스트_설정의_세션_값이_운영_설정과_같다() {
        // 테스트 application.yml 이 운영 application.yml 을 가리므로, 위 테스트가 운영 값을 검증하는지 여기서 보장한다.
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
        Properties main = yaml.getObject();
        for (String key : List.of("server.servlet.session.timeout", "server.servlet.session.cookie.name",
                "server.servlet.session.cookie.http-only", "server.servlet.session.cookie.same-site",
                "spring.session.jdbc.initialize-schema", "spring.session.jdbc.flush-mode")) {
            assertThat(main.getProperty(key)).as(key).isNotNull();
            assertThat(env.getProperty(key)).as(key).isEqualTo(main.getProperty(key));
        }
    }

    @Test
    void 읽을_수_없는_세션_값이면_401이다() {
        HttpLoginClient.LoginResult login = client.loginAdmin(baseUrl);
        int updated = jdbc.update("UPDATE SPRING_SESSION_ATTRIBUTES SET ATTRIBUTE_BYTES = ?", (Object) new byte[]{1, 2, 3});
        assertThat(updated).isPositive();

        HttpResponse<String> res = client.get(baseUrl, "/api/v1/auth/session", login.cookie());

        assertThat(res.statusCode()).isEqualTo(401);
    }

    @Test
    void MCP_키_요청과_SDK_요청과_health와_거부된_익명_요청은_세션을_만들지_않는다() {
        int before = sessionRows();

        assertThat(client.get(baseUrl, "/actuator/health", null).statusCode()).isEqualTo(200);
        // 거부된 익명 요청: 기본 HttpSessionRequestCache 가 요청을 새 세션에 저장하면 안 된다(누구나 DB 행을 늘릴 수 있음).
        for (String denied : List.of("/actuator/env", "/h2-console/x")) {
            HttpResponse<String> res = client.get(baseUrl, denied, null);
            assertThat(res.statusCode()).as(denied).isEqualTo(403);
            assertThat(HttpLoginClient.sessionSetCookieHeader(res)).as(denied + " Set-Cookie").isEmpty();
        }
        int mcp = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/mcp/projects"))
                .header("Authorization", "Bearer " + FAKE_MCP_KEY).GET(), null).statusCode();
        assertThat(mcp).isEqualTo(401);
        int sdk = client.send(HttpRequest.newBuilder(URI.create(baseUrl + SDK_VERSION))
                .header("X-Daram-Client-Key", FAKE_SDK_KEY).GET(), null).statusCode();
        assertThat(sdk).isEqualTo(401);

        assertThat(sessionRows()).isEqualTo(before);
    }

    private int sessionRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION", Integer.class);
    }
}
