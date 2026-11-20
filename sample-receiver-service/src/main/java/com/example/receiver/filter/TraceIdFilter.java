package com.example.receiver.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 모든 HTTP 요청/응답에 공통 거래 추적 ID(X-Trace-Id)를 부여하는 서블릿 필터
 * - 클라이언트가 전달한 트레이스 ID가 있으면 계승하고, 없으면 신규 생성
 * - 모든 응답 헤더(성공, 인증실패 401, 서버오류 500 등)에 무조건 'X-Trace-Id'를 자동 주입
 * - 서버 내부 로깅 추적을 위해 SLF4J MDC(Mapped Diagnostic Context)에 바인딩
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String TRACE_HEADER = "X-Trace-Id";
    public static final String TRACE_ID_ATTRIBUTE = "TRACE_ID";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        // 1. 요청 헤더에서 트레이스 ID 확인 (X-Trace-Id, X-Request-Id, X-Correlation-Id 순서로 확인)
        String traceId = request.getHeader(TRACE_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = request.getHeader("X-Request-Id");
        }
        if (traceId == null || traceId.isBlank()) {
            traceId = request.getHeader("X-Correlation-Id");
        }

        // 헤더에 없으면 신규 발급 (형식: tr-<uuid8자리>)
        if (traceId == null || traceId.isBlank()) {
            traceId = "tr-" + UUID.randomUUID().toString().substring(0, 12);
        }

        // 2. 컨트롤러에서 사용할 수 있도록 request attribute에 저장
        request.setAttribute(TRACE_ID_ATTRIBUTE, traceId);

        // 3. 응답 헤더에 무조건 X-Trace-Id 주입
        response.setHeader(TRACE_HEADER, traceId);

        // 4. 서버 로그용 MDC에 바인딩 (모든 log.info에 자동 매핑)
        MDC.put("traceId", traceId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove("traceId");
        }
    }
}
