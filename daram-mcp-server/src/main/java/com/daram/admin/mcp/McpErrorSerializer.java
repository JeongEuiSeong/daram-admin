package com.daram.admin.mcp;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import io.modelcontextprotocol.spec.McpError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jackson.JsonComponent;

import java.io.IOException;

/**
 * MCP SDK 는 읽을 수 없는 요청에 예외 객체를 HTTP 본문으로 내보낸다.
 * 예외 메시지에도 클래스 이름과 자바 오류 문구가 들어 있어 고정 문장만 내보낸다.
 * SDK 전송 계층의 로그는 요청 본문을 담을 수 있어 껐으므로(application.yml), 거부한 사실은 여기서 내용 없이 남긴다.
 */
@JsonComponent
class McpErrorSerializer extends JsonSerializer<McpError> {

    private static final Logger log = LoggerFactory.getLogger(McpErrorSerializer.class);

    @Override
    public void serialize(McpError value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        log.warn("[MCP 요청 형식 오류] 처리할 수 없는 요청을 거부했습니다.");
        gen.writeStartObject();
        gen.writeStringField("message", SafeErrorTransport.REQUEST_FAILED);
        gen.writeEndObject();
    }
}
