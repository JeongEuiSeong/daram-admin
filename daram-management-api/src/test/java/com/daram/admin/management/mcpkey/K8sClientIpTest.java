package com.daram.admin.management.mcpkey;

import org.apache.catalina.Valve;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.RemoteIpValve;
import org.apache.catalina.valves.ValveBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.autoconfigure.web.embedded.TomcatWebServerFactoryCustomizer;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * k8s 프로필의 요청자 IP 판정을 실제 순서(Tomcat RemoteIpValve → ClientIpResolver)로 검증한다.
 * MockMvc는 밸브를 거치지 않으므로, 배포 설정 파일을 읽어 Spring Boot가 쿠버네티스에서 만드는 밸브를 그대로 쓴다.
 */
class K8sClientIpTest {

    private ServerProperties server;
    private McpKeyProperties mcp;
    private RemoteIpValve valve;

    @BeforeEach
    void setUp() throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new YamlPropertySourceLoader()
                .load("k8s", new ClassPathResource("application-k8s.yml")).get(0));
        env.getPropertySources().addFirst(new MockPropertySource()
                .withProperty("spring.main.cloud-platform", "kubernetes"));
        server = Binder.get(env).bindOrCreate("server", ServerProperties.class);
        mcp = Binder.get(env).bindOrCreate("daram.mcp", McpKeyProperties.class);

        TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
        new TomcatWebServerFactoryCustomizer(env, server).customize(factory);
        valve = factory.getEngineValves().stream()
                .filter(RemoteIpValve.class::isInstance).map(RemoteIpValve.class::cast).findFirst().orElseThrow();
    }

    private String resolve(String peer, String xff) throws Exception {
        Connector connector = new Connector();
        org.apache.coyote.Request coyoteRequest = new org.apache.coyote.Request();
        coyoteRequest.getMimeHeaders().addValue("X-Forwarded-For").setString(xff);
        Request request = new Request(connector);
        request.setCoyoteRequest(coyoteRequest);
        request.setRemoteAddr(peer);
        Response response = new Response();
        response.setCoyoteResponse(new org.apache.coyote.Response());
        response.setRequest(request);

        // 밸브는 처리 후 주소를 되돌리므로, 다음 밸브 자리(필터가 실행되는 시점)에서 판정한다.
        String[] resolved = new String[1];
        Valve next = new ValveBase() {
            @Override
            public void invoke(Request req, Response res) {
                resolved[0] = new ClientIpResolver(mcp).resolve(req);
            }
        };
        valve.setNext(next);
        valve.invoke(request, response);
        return resolved[0];
    }

    @ParameterizedTest(name = "peer={0}, xff={1} -> {2}")
    @DisplayName("파드 대역 밖 주소는 사설 IP라도 프록시로 믿지 않는다")
    @CsvSource(delimiter = '|', value = {
            "10.42.1.5    | 203.0.113.7                     | 203.0.113.7",
            "10.42.1.5    | 1.2.3.4, 203.0.113.7            | 203.0.113.7",
            "10.42.1.5    | 1.2.3.4, 192.168.0.50           | 192.168.0.50",
            "10.42.1.5    | evil, 192.168.0.50              | 192.168.0.50",
            "10.42.1.5    | 1.2.3.4, 203.0.113.7, 10.42.2.9 | 203.0.113.7",
            "192.168.0.50 | 1.2.3.4                         | 192.168.0.50"})
    void onlyPodRangeIsTrusted(String peer, String xff, String expected) throws Exception {
        assertThat(resolve(peer, xff)).isEqualTo(expected);
    }

    @Test
    @DisplayName("k8s 프로필에는 밸브 정규식과 CIDR이 모두 설정돼 있다")
    void bothTrustSettingsPresent() {
        assertThat(server.getTomcat().getRemoteip().getInternalProxies())
                .isEqualTo("10\\.42\\.\\d{1,3}\\.\\d{1,3}");
        assertThat(mcp.getTrustedProxyCidrs()).containsExactly("10.42.0.0/16");
    }
}
