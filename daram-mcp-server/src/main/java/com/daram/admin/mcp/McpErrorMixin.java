package com.daram.admin.mcp;

import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import io.modelcontextprotocol.spec.McpError;
import org.springframework.boot.jackson.JsonMixin;

/** MCP SDK 는 잘못된 요청에 예외 객체를 본문으로 내보낸다. 스택트레이스가 나가지 않게 메시지만 남긴다. */
@JsonMixin(McpError.class)
@JsonIncludeProperties("message")
abstract class McpErrorMixin {
}
