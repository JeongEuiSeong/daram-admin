package com.daram.admin.agent.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * 에이전트 호출 토큰과 접속을 허용할 대상.
 * 내부망 진단이 목적이라 사설 대역을 막지 않는다. 대신 운영자가 적은 대상만 허용하고, 목록이 비면 모두 거부한다.
 *
 * @param token          호출자가 X-Daram-Agent-Token 헤더로 보내야 하는 값. 없거나 짧으면 기동하지 않는다
 * @param allowedTargets "host", "host:port", "*.suffix" 형식. 포트를 적지 않으면 모든 포트를 허용한다
 */
@ConfigurationProperties(prefix = "daram.agent")
public record AgentSecurityProperties(String token, List<String> allowedTargets) {

    private static final int MIN_TOKEN_LENGTH = 32;

    public AgentSecurityProperties {
        if (token == null || token.trim().length() < MIN_TOKEN_LENGTH) {
            throw new IllegalArgumentException(
                    "DARAM_AGENT_TOKEN(daram.agent.token)에 " + MIN_TOKEN_LENGTH + "자 이상의 토큰을 지정해야 합니다.");
        }
        token = token.trim();
        allowedTargets = allowedTargets == null ? List.of() : allowedTargets.stream()
                .map(target -> target.trim().toLowerCase(Locale.ROOT))
                .filter(target -> !target.isEmpty())
                .toList();
    }

    public boolean allows(String targetUrl) {
        URI uri;
        try {
            uri = URI.create(targetUrl);
        } catch (IllegalArgumentException e) {
            return false;
        }
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        if (uri.getHost() == null || !(https || "http".equalsIgnoreCase(uri.getScheme()))) {
            return false;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String hostAndPort = host + ":" + (uri.getPort() != -1 ? uri.getPort() : https ? 443 : 80);
        return allowedTargets.stream().anyMatch(target -> target.startsWith("*.")
                ? host.endsWith(target.substring(1)) || hostAndPort.endsWith(target.substring(1))
                : host.equals(target) || hostAndPort.equals(target));
    }

    /** 로그에 토큰이 남지 않게 한다. */
    @Override
    public String toString() {
        return "AgentSecurityProperties[token=***, allowedTargets=" + allowedTargets + "]";
    }
}
