package com.daram.admin.mcp;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import io.modelcontextprotocol.spec.McpError;
import org.springframework.boot.jackson.JsonComponent;

import java.io.IOException;

/**
 * MCP SDK 는 읽을 수 없는 요청에 예외 객체를 HTTP 본문으로 내보낸다.
 * 예외 메시지에도 클래스 이름과 자바 오류 문구가 들어 있어 고정 문장만 내보낸다.
 */
@JsonComponent
class McpErrorSerializer extends JsonSerializer<McpError> {

    @Override
    public void serialize(McpError value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        gen.writeStartObject();
        gen.writeStringField("message", SafeErrorTransport.REQUEST_FAILED);
        gen.writeEndObject();
    }
}
