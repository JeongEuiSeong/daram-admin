package com.daram.admin.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * SDK 의 내부 오류(-32603)에는 자바 예외 메시지가 그대로 들어 있다. 서버와 전송 계층 사이에서
 * 요청 id 는 지키고 문장만 고정 문장으로 바꾼다. 도구 결과(isError)는 건드리지 않는다.
 */
class SafeErrorTransport implements McpStatelessServerTransport {

    static final String REQUEST_FAILED = "MCP 요청을 처리할 수 없습니다. 요청 형식을 확인하세요.";
    static final String UNKNOWN_METHOD = "지원하지 않는 MCP 메서드입니다.";

    private static final Logger log = LoggerFactory.getLogger(SafeErrorTransport.class);

    private final McpStatelessServerTransport delegate;

    SafeErrorTransport(McpStatelessServerTransport delegate) {
        this.delegate = delegate;
    }

    @Override
    public void setMcpHandler(McpStatelessServerHandler handler) {
        delegate.setMcpHandler(new SafeErrorHandler(handler));
    }

    @Override
    public Mono<Void> closeGracefully() {
        return delegate.closeGracefully();
    }

    @Override
    public List<String> protocolVersions() {
        return delegate.protocolVersions();
    }

    private record SafeErrorHandler(McpStatelessServerHandler delegate) implements McpStatelessServerHandler {

        @Override
        public Mono<JSONRPCResponse> handleRequest(McpTransportContext context, JSONRPCRequest request) {
            // defer: 파라미터 변환 오류는 Mono 가 아니라 호출 도중에 던져진다
            return Mono.defer(() -> delegate.handleRequest(context, request))
                    .map(response -> isInternalError(response) ? failed(request) : response)
                    .onErrorResume(e -> Mono.just(isUnknownMethod(e)
                            ? error(request, ErrorCodes.METHOD_NOT_FOUND, UNKNOWN_METHOD)
                            : failed(request)));
        }

        @Override
        public Mono<Void> handleNotification(McpTransportContext context, JSONRPCNotification notification) {
            return delegate.handleNotification(context, notification);
        }

        private static boolean isInternalError(JSONRPCResponse response) {
            return response.error() != null && response.error().code() == ErrorCodes.INTERNAL_ERROR;
        }

        /** SDK 는 처리기가 없는 메서드일 때만 JSON-RPC 오류가 없는 McpError 를 낸다. */
        private static boolean isUnknownMethod(Throwable e) {
            return e instanceof McpError error && error.getJsonRpcError() == null;
        }

        private static JSONRPCResponse failed(JSONRPCRequest request) {
            // 처리기가 있는 메서드만 여기에 오므로 이름은 정해진 값이다. 예외 메시지는 요청 내용을 담을 수 있어 남기지 않는다
            log.warn("[MCP 요청 처리 실패] method={}", request.method());
            return error(request, ErrorCodes.INTERNAL_ERROR, REQUEST_FAILED);
        }

        private static JSONRPCResponse error(JSONRPCRequest request, int code, String message) {
            return new JSONRPCResponse(request.jsonrpc(), request.id(), null, new JSONRPCError(code, message, null));
        }
    }
}
