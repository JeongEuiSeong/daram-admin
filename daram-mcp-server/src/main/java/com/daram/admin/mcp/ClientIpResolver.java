package com.daram.admin.mcp;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 관리 서버에 알릴 요청자 IP 하나를 정한다. 직접 연결한 상대가 신뢰 대역일 때만 Cloudflare 가 붙인
 * CF-Connecting-IP 를 쓰고, 그 밖에는 remoteAddr 를 쓴다. 들어온 X-Forwarded-For 는 보지 않는다.
 */
class ClientIpResolver {

    private static final String CF_CONNECTING_IP = "CF-Connecting-IP";
    private static final String OCTET = "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern IPV4 = Pattern.compile(OCTET + "(\\." + OCTET + "){3}");
    /** 콜론이 있고 16진수로 시작하는 값만 넘긴다. 이 형태는 InetAddress 가 DNS 를 조회하지 않고 해석하거나 실패한다. */
    private static final Pattern IPV6_CANDIDATE = Pattern.compile("(?=[^:]*:)[0-9a-fA-F:][0-9a-fA-F:.]{1,44}");

    private final List<Cidr> trustedProxies;

    ClientIpResolver(List<String> trustedProxyCidrs) {
        this.trustedProxies = trustedProxyCidrs.stream().map(Cidr::parse).toList();
    }

    String resolve(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        boolean trusted = parseLiteral(remoteAddr)
                .filter(peer -> trustedProxies.stream().anyMatch(cidr -> cidr.contains(peer)))
                .isPresent();
        if (!trusted) {
            return remoteAddr;
        }
        List<String> values = Collections.list(request.getHeaders(CF_CONNECTING_IP));
        if (values.size() != 1) {
            return remoteAddr;
        }
        return parseLiteral(values.get(0).trim()).map(InetAddress::getHostAddress).orElse(remoteAddr);
    }

    private static Optional<InetAddress> parseLiteral(String value) {
        if (value == null || !(IPV4.matcher(value).matches() || IPV6_CANDIDATE.matcher(value).matches())) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.getByName(value));
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
    }

    private record Cidr(byte[] network, int prefixLength) {

        /** "주소/길이" 또는 주소 하나. 잘못된 값이면 기동이 실패한다. */
        static Cidr parse(String text) {
            String[] parts = text.trim().split("/", 2);
            byte[] network = parseLiteral(parts[0]).map(InetAddress::getAddress).orElseThrow(() -> invalid(text));
            int max = network.length * 8;
            int length = max;
            if (parts.length == 2) {
                try {
                    length = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    throw invalid(text);
                }
            }
            if (length < 0 || length > max) {
                throw invalid(text);
            }
            return new Cidr(network, length);
        }

        boolean contains(InetAddress address) {
            byte[] candidate = address.getAddress();
            if (candidate.length != network.length) {
                return false;
            }
            for (int bit = 0; bit < prefixLength; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((candidate[bit / 8] & mask) != (network[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }

        private static IllegalArgumentException invalid(String text) {
            return new IllegalArgumentException("신뢰 프록시 대역이 올바르지 않습니다: '" + text + "'");
        }
    }
}
