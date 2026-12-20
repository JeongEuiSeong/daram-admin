package com.daram.admin.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * /mcp 입구. 허용하지 않은 Origin 은 403, Bearer 키가 없으면 401 로 끝낸다.
 * 키가 유효한지는 판단하지 않는다(관리 서버의 몫). 키는 요청 속성에만 담고 로그에 남기지 않는다.
 */
class McpAuthFilter extends OncePerRequestFilter {

    static final String CREDENTIALS_ATTR = "daram.mcp.credentials";

    /** RFC 6750 의 b68token. 공백이나 제어 문자가 든 값은 헤더로 다시 내보내지 않는다. */
    private static final Pattern BEARER =
            Pattern.compile("bearer +([A-Za-z0-9._~+/-]+=*) *", Pattern.CASE_INSENSITIVE);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ClientIpResolver clientIpResolver;
    private final Set<String> allowedOrigins;

    McpAuthFilter(McpRequestProperties properties) {
        this.clientIpResolver = new ClientIpResolver(properties.trustedProxyCidrs());
        this.allowedOrigins = Set.copyOf(properties.allowedOrigins());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Origin 은 브라우저만 보낸다. MCP 규격의 DNS 리바인딩 방어
        if (!allowedOrigins.containsAll(Collections.list(request.getHeaders(HttpHeaders.ORIGIN)))) {
            writeError(response, 403, "ORIGIN_NOT_ALLOWED", "허용되지 않은 Origin입니다.");
            return;
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        Matcher bearer = BEARER.matcher(authorization == null ? "" : authorization);
        if (!bearer.matches()) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            writeError(response, 401, "MCP_KEY_REQUIRED",
                    "MCP 키가 필요합니다. Authorization 헤더에 'Bearer <MCP 키>'를 넣어 주세요.");
            return;
        }
        request.setAttribute(CREDENTIALS_ATTR,
                new RequestCredentials(bearer.group(1), clientIpResolver.resolve(request)));
        chain.doFilter(request, response);
    }

    /** 관리 서버와 같은 오류 형식. */
    private static void writeError(HttpServletResponse response, int status, String error, String message)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("error", error);
        body.put("message", message);
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(JSON.writeValueAsBytes(body));
    }
}
