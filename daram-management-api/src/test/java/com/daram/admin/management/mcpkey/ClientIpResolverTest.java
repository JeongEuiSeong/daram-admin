package com.daram.admin.management.mcpkey;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientIpResolverTest {

    private static final String PROXY = "10.42.0.7";

    private static ClientIpResolver resolver(String... cidrs) {
        McpKeyProperties p = new McpKeyProperties();
        p.setTrustedProxyCidrs(List.of(cidrs));
        return new ClientIpResolver(p);
    }

    private static MockHttpServletRequest request(String remoteAddr, String... xff) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr(remoteAddr);
        for (String v : xff) {
            r.addHeader("X-Forwarded-For", v);
        }
        return r;
    }

    private static String viaProxy(String... xff) {
        return resolver("10.42.0.0/16").resolve(request(PROXY, xff));
    }

    @Test
    @DisplayName("신뢰 대역에서 온 요청만 X-Forwarded-For를 쓴다")
    void xffTrustedOnlyFromProxyCidr() {
        assertThat(viaProxy("203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(resolver("10.42.0.0/16").resolve(request("10.43.0.1", "203.0.113.7"))).isEqualTo("10.43.0.1");
        assertThat(viaProxy()).isEqualTo(PROXY);
    }

    @Test
    @DisplayName("신뢰 대역 설정이 없으면 아무도 믿지 않는다")
    void nobodyTrustedByDefault() {
        assertThat(resolver().resolve(request(PROXY, "203.0.113.7"))).isEqualTo(PROXY);
    }

    @Test
    @DisplayName("클라이언트가 앞에 끼워 넣은 값은 무시하고 오른쪽부터 신뢰 대역 밖 주소를 고른다")
    void spoofedFirstEntryIgnored() {
        assertThat(viaProxy("1.2.3.4, 203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(viaProxy("1.2.3.4, 203.0.113.7, 10.42.1.9")).isEqualTo("203.0.113.7");
        assertThat(viaProxy("1.2.3.4", "203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("모든 항목이 신뢰 대역이면 remoteAddr를 쓴다")
    void allTrustedFallsBack() {
        assertThat(viaProxy("10.42.3.3, 10.42.1.9")).isEqualTo(PROXY);
    }

    @ParameterizedTest
    @DisplayName("IP 리터럴이 아닌 값은 조회하지 않고 remoteAddr를 쓴다")
    @ValueSource(strings = {"localhost", "example.com", "unknown", "999.1.1.1", "1.2.3", "1", "127.1", "1.2.3.4:80",
            ":::1", ".:1", "fe80::1%lo0", "[::1]", "1.2.3.4, evil", "1.2.3.4,", "", "dead.beef", "1.2.3.4\n"})
    void nonLiteralFallsBack(String value) {
        assertThat(viaProxy(value)).isEqualTo(value.equals("1.2.3.4\n") ? "1.2.3.4" : PROXY);
    }

    @Test
    @DisplayName("IPv6는 표기를 통일해 같은 주소가 하나로 집계된다")
    void ipv6IsCanonicalized() {
        assertThat(viaProxy("2001:DB8::1")).isEqualTo(viaProxy("2001:db8:0:0:0:0:0:1"));
        assertThat(resolver("10.42.0.0/16").resolve(request("::ffff:10.42.0.7", "203.0.113.7")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("잘못된 신뢰 대역 설정은 기동 시점에 드러난다")
    void invalidCidrFailsFast() {
        assertThatThrownBy(() -> resolver("not-a-cidr")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("k8s 프로필은 파드 대역만 믿고 기본 프로필은 설정하지 않는다")
    void onlyK8sProfileTrustsPodCidr() throws Exception {
        var loader = new YamlPropertySourceLoader();
        assertThat(loader.load("k8s", new ClassPathResource("application-k8s.yml")).get(0)
                .getProperty("daram.mcp.trusted-proxy-cidrs[0]")).hasToString("10.42.0.0/16");
        assertThat(new McpKeyProperties().getTrustedProxyCidrs()).isEmpty();
    }
}
