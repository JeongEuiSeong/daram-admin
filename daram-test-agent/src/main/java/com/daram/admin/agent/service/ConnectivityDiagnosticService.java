package com.daram.admin.agent.service;

import com.daram.admin.agent.security.AgentSecurityProperties;
import com.daram.admin.agent.security.TargetNotAllowedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ConnectivityDiagnosticService {

    private final AgentSecurityProperties securityProperties;

    /** 허용 목록 검사는 여기 한 곳에 둔다. API 호출 테스트도 반드시 이 진단을 먼저 거친다. */
    public DiagnosticResult diagnose(String targetUrl, int timeoutMs) {
        if (!securityProperties.allows(targetUrl)) {
            throw new TargetNotAllowedException();
        }
        DiagnosticResult result = new DiagnosticResult();
        result.setTargetUrl(targetUrl);

        try {
            URI uri = URI.create(targetUrl);
            String host = uri.getHost();
            boolean isHttps = "https".equalsIgnoreCase(uri.getScheme());
            int port = uri.getPort() != -1 ? uri.getPort() : (isHttps ? 443 : 80);

            // 1. DNS Resolution
            long dnsStart = System.currentTimeMillis();
            InetAddress[] addresses = InetAddress.getAllByName(host);
            long dnsDuration = System.currentTimeMillis() - dnsStart;
            result.setDnsResolved(true);
            result.setDnsDurationMs(dnsDuration);

            List<String> resolvedIps = new ArrayList<>();
            for (InetAddress addr : addresses) {
                resolvedIps.add(addr.getHostAddress());
            }
            result.setResolvedIps(resolvedIps);

            // 2. TCP Connection
            long tcpStart = System.currentTimeMillis();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), timeoutMs);
                long tcpDuration = System.currentTimeMillis() - tcpStart;
                result.setTcpConnected(true);
                result.setTcpDurationMs(tcpDuration);

                // 3. TLS Handshake (if HTTPS)
                if (isHttps) {
                    long tlsStart = System.currentTimeMillis();
                    SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                    try (SSLSocket sslSocket = (SSLSocket) factory.createSocket(socket, host, port, true)) {
                        sslSocket.startHandshake();
                        long tlsDuration = System.currentTimeMillis() - tlsStart;
                        result.setTlsSuccess(true);
                        result.setTlsDurationMs(tlsDuration);
                        result.setTlsProtocol(sslSocket.getSession().getProtocol());
                        result.setCipherSuite(sslSocket.getSession().getCipherSuite());
                    }
                }
            }

            result.setOverallSuccess(true);

        } catch (Exception e) {
            log.warn("Diagnostic failed for {}: {}", targetUrl, e.getMessage());
            result.setOverallSuccess(false);
            result.setErrorMessage(e.getMessage());
        }

        return result;
    }

    @lombok.Data
    public static class DiagnosticResult {
        private String targetUrl;
        private boolean overallSuccess;
        private String errorMessage;
        private boolean dnsResolved;
        private long dnsDurationMs;
        private List<String> resolvedIps;
        private boolean tcpConnected;
        private long tcpDurationMs;
        private boolean tlsSuccess;
        private long tlsDurationMs;
        private String tlsProtocol;
        private String cipherSuite;
    }
}
