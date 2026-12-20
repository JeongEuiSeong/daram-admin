package com.daram.admin.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.WebMvcStatelessServerTransport;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.servlet.function.ServerRequest;

import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
class McpServerConfig {

    private static final int AUTH_ORDER = 0;

    /** 서블릿 URL 패턴은 컨테이너가 디코딩·정규화한 경로와 비교하므로 /%6dcp 같은 표기로 비켜 갈 수 없다. */
    @Bean
    FilterRegistrationBean<McpAuthFilter> mcpAuthFilter(McpRequestProperties request,
                                                        McpServerStreamableHttpProperties server) {
        FilterRegistrationBean<McpAuthFilter> registration =
                new FilterRegistrationBean<>(new McpAuthFilter(request));
        registration.addUrlPatterns(server.getMcpEndpoint(), server.getMcpEndpoint() + "/*");
        registration.setOrder(AUTH_ORDER);
        return registration;
    }

    /** 인증(401)과 Origin(403) 다음에 크기를 본다. */
    @Bean
    FilterRegistrationBean<McpBodyLimitFilter> mcpBodyLimitFilter(McpRequestProperties request,
                                                                  McpServerStreamableHttpProperties server) {
        FilterRegistrationBean<McpBodyLimitFilter> registration =
                new FilterRegistrationBean<>(new McpBodyLimitFilter(request.maxRequestBody()));
        registration.addUrlPatterns(server.getMcpEndpoint(), server.getMcpEndpoint() + "/*");
        registration.setOrder(AUTH_ORDER + 1);
        return registration;
    }

    /** 자동 설정의 전송 계층을 대신한다. 다른 점은 요청의 자격 정보를 도구에 넘기는 contextExtractor 하나다. */
    @Bean
    WebMvcStatelessServerTransport mcpTransport(@Qualifier("mcpServerObjectMapper") ObjectMapper objectMapper,
                                                McpServerStreamableHttpProperties server) {
        return WebMvcStatelessServerTransport.builder()
                .jsonMapper(new JacksonMcpJsonMapper(objectMapper))
                .messageEndpoint(server.getMcpEndpoint())
                .contextExtractor(McpServerConfig::credentials)
                .build();
    }

    /** MCP 서버가 쓰는 전송 계층. HTTP 경로는 위 빈이 맡고, 이 빈은 내부 오류 문장만 가린다. */
    @Bean
    @Primary
    SafeErrorTransport safeErrorTransport(WebMvcStatelessServerTransport mcpTransport) {
        return new SafeErrorTransport(mcpTransport);
    }

    @Bean
    List<SyncToolSpecification> batchReportToolSpecifications(BatchReportTools tools) {
        return tools.specifications();
    }

    private static McpTransportContext credentials(ServerRequest request) {
        Object credentials = request.servletRequest().getAttribute(McpAuthFilter.CREDENTIALS_ATTR);
        if (credentials == null) {
            throw new IllegalStateException("McpAuthFilter 를 거치지 않은 요청입니다.");
        }
        return McpTransportContext.create(Map.of(BatchReportTools.CREDENTIALS, credentials));
    }
}
