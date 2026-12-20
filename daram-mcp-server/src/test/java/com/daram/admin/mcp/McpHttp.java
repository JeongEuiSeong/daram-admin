package com.daram.admin.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

/** 실제 포트로 MCP 요청을 보내는 테스트 클라이언트. */
class McpHttp {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String base;

    McpHttp(int port) {
        this.base = "http://127.0.0.1:" + port;
    }

    HttpResponse<String> get(String path, String... headers) throws Exception {
        return send(request(path, headers).GET());
    }

    HttpResponse<String> post(String body, String... headers) throws Exception {
        return postTo("/mcp", body, headers);
    }

    HttpResponse<String> postTo(String path, String body, String... headers) throws Exception {
        return send(request(path, headers).POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    /** JSON-RPC 요청을 보내고 result 를 돌려준다. */
    JsonNode rpc(String method, Map<String, Object> params, String... headers) throws Exception {
        HttpResponse<String> response = post(rpcBody(method, params), headers);
        if (response.statusCode() != 200) {
            throw new AssertionError(response.statusCode() + " " + response.body());
        }
        JsonNode body = JSON.readTree(response.body());
        if (!body.has("result")) {
            throw new AssertionError("result 없음: " + response.body());
        }
        return body.get("result");
    }

    JsonNode callTool(String name, Map<String, Object> arguments, String... headers) throws Exception {
        return rpc("tools/call", Map.of("name", name, "arguments", arguments), headers);
    }

    static String rpcBody(String method, Map<String, Object> params) throws Exception {
        return JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
    }

    private HttpRequest.Builder request(String path, String... headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream");
        if (headers.length > 0) {
            builder.headers(headers);
        }
        return builder;
    }

    private HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
