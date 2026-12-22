package com.daram.admin.mcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientIpResolverTest {

    private static final String CF = "CF-Connecting-IP";

    private static String resolve(List<String> cidrs, String peer, String... cfValues) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        request.addHeader("X-Forwarded-For", "198.51.100.1, 198.51.100.2");
        for (String value : cfValues) {
            request.addHeader(CF, value);
        }
        return new ClientIpResolver(cidrs).resolve(request);
    }

    @ParameterizedTest(name = "{0} 안의 {1}")
    @CsvSource({
            "10.42.0.0/16, 10.42.255.254",
            "10.42.128.0/17, 10.42.200.1",
            "10.42.3.4, 10.42.3.4",
            "fd00:42::/32, fd00:42:1::9",
            "0.0.0.0/0, 8.8.8.8"})
    @DisplayName("신뢰 대역에서 온 CF-Connecting-IP를 쓴다")
    void trustedPeer(String cidr, String peer) {
        assertThat(resolve(List.of(cidr), peer, "203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @ParameterizedTest(name = "{0} 밖의 {1}")
    @CsvSource({
            "10.42.0.0/16, 10.43.0.1",
            "10.42.128.0/17, 10.42.127.255",
            "10.42.3.4, 10.42.3.5",
            "0.0.0.0/0, fd00::1",
            "fd00:42::/32, 10.42.0.1"})
    @DisplayName("신뢰 대역 밖에서 온 CF-Connecting-IP는 무시한다")
    void untrustedPeer(String cidr, String peer) {
        assertThat(resolve(List.of(cidr), peer, "203.0.113.7")).isEqualTo(peer);
    }

    @Test
    @DisplayName("신뢰 목록이 비어 있으면 항상 remoteAddr다")
    void emptyListTrustsNobody() {
        assertThat(resolve(List.of(), "127.0.0.1", "203.0.113.7")).isEqualTo("127.0.0.1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "203.0.113.7, 198.51.100.9", "203.0.113.999", "", "evil\r\nX: y", "::zz", "dead:beef"})
    @DisplayName("IP 리터럴이 아니면 remoteAddr를 쓴다")
    void nonLiteralIsIgnored(String value) {
        assertThat(resolve(List.of("10.42.0.0/16"), "10.42.0.5", value)).isEqualTo("10.42.0.5");
    }

    @Test
    @DisplayName("헤더가 없거나 둘 이상이면 remoteAddr를 쓴다")
    void missingOrRepeatedHeader() {
        assertThat(resolve(List.of("10.42.0.0/16"), "10.42.0.5")).isEqualTo("10.42.0.5");
        assertThat(resolve(List.of("10.42.0.0/16"), "10.42.0.5", "203.0.113.7", "203.0.113.8")).isEqualTo("10.42.0.5");
    }

    @Test
    @DisplayName("IPv6 요청자도 받는다")
    void ipv6Client() {
        assertThat(resolve(List.of("10.42.0.0/16"), "10.42.0.5", "2001:db8::1")).isEqualTo("2001:db8:0:0:0:0:0:1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.42.0.0/33", "10.42.0.0/-1", "10.42.0.0/x", "lab.internal/16", "10.42.0.0/", ""})
    @DisplayName("잘못된 CIDR 설정은 기동 때 거부한다")
    void invalidCidrRejected(String cidr) {
        assertThatThrownBy(() -> new ClientIpResolver(List.of(cidr))).isInstanceOf(IllegalArgumentException.class);
    }
}
