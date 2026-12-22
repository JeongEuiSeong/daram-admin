package com.daram.admin.agent;

import com.daram.admin.agent.security.AgentSecurityProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 토큰이 없거나 허용 목록에 없는 대상이면 에이전트가 네트워크로 나가지 않아야 한다. */
@SpringBootTest(properties = {
        "daram.agent.token=" + AgentSecurityTest.TOKEN,
        "daram.agent.allowed-targets=127.0.0.1,*.allowed.invalid,pinned.invalid:8443"})
@AutoConfigureMockMvc
class AgentSecurityTest {

    static final String TOKEN = "test-token-0123456789-0123456789-abc";
    private static final String HEADER = "X-Daram-Agent-Token";

    @Autowired private MockMvc mvc;

    private HttpServer target;
    private final AtomicInteger hits = new AtomicInteger();

    @BeforeEach
    void startTarget() throws Exception {
        target = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        target.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        target.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://localhost:" + target.getAddress().getPort() + "/");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        target.start();
    }

    @AfterEach
    void stopTarget() {
        target.stop(0);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "wrong", TOKEN + "x"})
    void rejectsMissingOrWrongToken(String token) throws Exception {
        var execute = post("/api/v1/agent/execute").contentType(MediaType.APPLICATION_JSON).content(body(url("127.0.0.1", "/")));
        var diagnose = post("/api/v1/agent/diagnose").param("targetUrl", url("127.0.0.1", "/"));
        if (token != null) {
            execute.header(HEADER, token);
            diagnose.header(HEADER, token);
        }

        mvc.perform(execute).andExpect(status().isUnauthorized());
        mvc.perform(diagnose).andExpect(status().isUnauthorized());

        assertThat(hits).hasValue(0);
    }

    @Test
    void healthNeedsNoToken() throws Exception {
        mvc.perform(get("/api/v1/agent/health")).andExpect(status().isOk());
    }

    @Test
    void callsAllowedPrivateTargetWithToken() throws Exception {
        mvc.perform(post("/api/v1/agent/execute").header(HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body(url("127.0.0.1", "/"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(hits).hasValue(1);
    }

    @Test
    void rejectsTargetOutsideTheAllowListWithoutConnecting() throws Exception {
        mvc.perform(post("/api/v1/agent/execute").header(HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body(url("localhost", "/"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/agent/diagnose").header(HEADER, TOKEN).param("targetUrl", url("localhost", "/")))
                .andExpect(status().isForbidden());

        assertThat(hits).hasValue(0);
    }

    @Test
    void doesNotFollowRedirectsOutOfTheAllowList() throws Exception {
        mvc.perform(post("/api/v1/agent/execute").header(HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body(url("127.0.0.1", "/redirect"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusCode").value(302));

        assertThat(hits).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://a.allowed.invalid/x", "https://A.B.ALLOWED.invalid", "https://pinned.invalid:8443/"})
    void allowListAccepts(String url) {
        assertThat(properties().allows(url)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://allowed.invalid/", "http://evilallowed.invalid/", "https://pinned.invalid/",
            "http://127.0.0.1@evil.invalid/", "http://evil.invalid/#127.0.0.1", "http://evil.invalid\\@127.0.0.1/",
            "file:///etc/passwd", "ftp://127.0.0.1/", "127.0.0.1", "", "http://"})
    void allowListRejects(String url) {
        assertThat(properties().allows(url)).isFalse();
    }

    @Test
    void emptyAllowListRejectsEverything() {
        assertThat(new AgentSecurityProperties(TOKEN, null).allows("http://127.0.0.1/")).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "too-short"})
    void refusesToStartWithoutAStrongToken(String token) {
        assertThatThrownBy(() -> new AgentSecurityProperties(token, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DARAM_AGENT_TOKEN");
    }

    private static AgentSecurityProperties properties() {
        return new AgentSecurityProperties(TOKEN, List.of("127.0.0.1", "*.allowed.invalid", "pinned.invalid:8443"));
    }

    private String url(String host, String path) {
        return "http://" + host + ":" + target.getAddress().getPort() + path;
    }

    private static String body(String url) {
        return "{\"targetUrl\":\"" + url + "\",\"httpMethod\":\"GET\"}";
    }
}
