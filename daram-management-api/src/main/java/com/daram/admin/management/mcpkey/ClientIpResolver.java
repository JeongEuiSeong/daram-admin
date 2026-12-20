package com.daram.admin.management.mcpkey;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 요청자 IP 판정. 직접 연결한 상대가 신뢰 프록시 대역일 때만 X-Forwarded-For를 본다.
 * 프록시는 값을 뒤에 덧붙이므로 앞쪽 값은 클라이언트가 꾸밀 수 있다. 그래서 오른쪽부터 보며
 * 신뢰 대역 밖의 첫 주소를 쓴다. 그런 주소가 없거나 IP 리터럴이 아니면 remoteAddr를 쓴다.
 */
@Component
public class ClientIpResolver {

    private static final String X_FORWARDED_FOR = "X-Forwarded-For";
    private static final String OCTET = "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern IPV4 = Pattern.compile(OCTET + "(\\." + OCTET + "){3}");
    /** 콜론이 있고 16진수로 시작하는 값만 넘긴다. 이 형태는 InetAddress가 DNS를 조회하지 않고 해석하거나 실패한다. */
    private static final Pattern IPV6_CANDIDATE = Pattern.compile("(?=[^:]*:)[0-9a-fA-F:][0-9a-fA-F:.]{1,44}");

    private final List<IpAddressMatcher> trustedProxies;

    public ClientIpResolver(McpKeyProperties properties) {
        this.trustedProxies = properties.getTrustedProxyCidrs().stream().map(IpAddressMatcher::new).toList();
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddr = String.valueOf(request.getRemoteAddr());
        String peer = canonicalIp(remoteAddr).orElse(null);
        if (peer == null) {
            return remoteAddr;
        }
        if (!isTrusted(peer)) {
            return peer;
        }
        String[] entries = String.join(",", Collections.list(request.getHeaders(X_FORWARDED_FOR))).split(",", -1);
        for (int i = entries.length - 1; i >= 0; i--) {
            Optional<String> ip = canonicalIp(entries[i].trim());
            if (ip.isEmpty()) {
                return peer;
            }
            if (!isTrusted(ip.get())) {
                return ip.get();
            }
        }
        return peer;
    }

    private boolean isTrusted(String ip) {
        return trustedProxies.stream().anyMatch(m -> m.matches(ip));
    }

    /** IP 리터럴이면 표준 표기로 바꾼다(같은 IPv6 주소의 다른 표기가 따로 집계되지 않게 한다). */
    private static Optional<String> canonicalIp(String value) {
        if (IPV4.matcher(value).matches()) {
            return Optional.of(value);
        }
        if (!IPV6_CANDIDATE.matcher(value).matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.getByName(value).getHostAddress());
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
    }
}
