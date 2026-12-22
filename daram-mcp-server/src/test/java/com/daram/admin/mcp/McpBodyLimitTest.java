package com.daram.admin.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** 거부된 업로드의 연결 처리까지 보려고 소켓으로 직접 보낸다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpBodyLimitTest {

    private static final int LIMIT = 64 * 1024;
    private static final long HUGE = 1L << 30;
    private static final String AUTH = "Authorization: Bearer x\r\n";
    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";

    @LocalServerPort
    int port;

    @Test
    @DisplayName("정확히 64KB는 길이를 알리든 chunked로 보내든 받는다")
    void exactLimitAccepted() throws Exception {
        String body = padded(LIMIT);

        HttpResponse<String> response = new McpHttp(port).post(body, "Authorization", "Bearer x");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"result\"");

        try (Socket socket = open(AUTH + "Transfer-Encoding: chunked\r\nConnection: close\r\n", "POST", "application/json")) {
            writeChunk(socket, body.getBytes(StandardCharsets.UTF_8));
            write(socket, "0\r\n\r\n");
            assertThat(readAll(socket)).startsWith("HTTP/1.1 200").contains("\"result\"");
        }
    }

    @Test
    @DisplayName("Content-Length가 한도를 넘으면 본문을 기다리지 않고 413 JSON을 보낸다")
    void declaredTooLargeIsRejectedBeforeReading() throws Exception {
        for (long length : new long[]{LIMIT + 1, HUGE}) {
            // 본문을 한 바이트도 보내지 않는다. 서버가 읽으려 했다면 응답이 오지 않는다
            try (Socket socket = open(AUTH + "Content-Length: " + length + "\r\n", "POST", "application/json")) {
                assertTooLarge(readResponse(socket));
            }
        }
    }

    @Test
    @DisplayName("chunked 본문은 읽으면서 세고, 끝을 기다리지 않고 413을 보낸다")
    void chunkedTooLargeIsRejectedWhileReading() throws Exception {
        try (Socket socket = open(AUTH + "Transfer-Encoding: chunked\r\n", "POST", "application/json")) {
            writeChunk(socket, new byte[LIMIT + 1]);
            assertTooLarge(readResponse(socket));
        }
    }

    @Test
    @DisplayName("거부한 업로드의 나머지를 끝까지 읽지 않고 연결을 끊는다")
    void rejectedUploadIsNotDrained() throws Exception {
        for (String framing : new String[]{"Content-Length: " + HUGE, "Transfer-Encoding: chunked"}) {
            long sent = 0;
            byte[] block = new byte[64 * 1024];
            boolean closed = false;
            try (Socket socket = open(AUTH + framing + "\r\n", "POST", "application/json")) {
                while (sent < HUGE) {
                    if (framing.startsWith("Transfer")) {
                        writeChunk(socket, block);
                    } else {
                        socket.getOutputStream().write(block);
                    }
                    sent += block.length;
                }
            } catch (IOException e) {
                closed = true;
            }
            assertThat(closed).as(framing + ": 서버가 연결을 끊어야 한다").isTrue();
            // 서버가 버리는 2MB에 양쪽 소켓 버퍼를 더한 여유
            assertThat(sent).as(framing).isLessThan(32L << 20);
        }
    }

    @Test
    @DisplayName("키 없음 401과 Origin 403이 크기 검사보다 먼저다")
    void authenticationComesFirst() throws Exception {
        String length = "Content-Length: " + HUGE + "\r\n";
        try (Socket socket = open(length, "POST", "application/json")) {
            assertThat(readResponse(socket)).startsWith("HTTP/1.1 401").contains("MCP_KEY_REQUIRED");
        }
        try (Socket socket = open(AUTH + "Origin: https://evil.example\r\n" + length, "POST", "application/json")) {
            assertThat(readResponse(socket)).startsWith("HTTP/1.1 403").contains("ORIGIN_NOT_ALLOWED");
        }
        // 스프링의 폼 필터가 PUT 폼 본문을 인증보다 먼저 통째로 읽지 않아야 한다
        try (Socket socket = open(length, "PUT", "application/x-www-form-urlencoded")) {
            assertThat(readResponse(socket)).startsWith("HTTP/1.1 401");
        }
    }

    @Test
    @DisplayName("깨진 chunked 본문은 500이 아니라 400이다")
    void brokenChunkIsBadRequest() throws Exception {
        try (Socket socket = open(AUTH + "Transfer-Encoding: chunked\r\n", "POST", "application/json")) {
            write(socket, "zz\r\n");
            assertThat(readResponse(socket)).startsWith("HTTP/1.1 400");
        }
    }

    private static void assertTooLarge(String response) throws IOException {
        assertThat(response).startsWith("HTTP/1.1 413").containsIgnoringCase("Connection: close");
        JsonNode json = new ObjectMapper().readTree(response.substring(response.indexOf("\r\n\r\n") + 4));
        assertThat(json.get("status").asInt()).isEqualTo(413);
        assertThat(json.get("error").asText()).isEqualTo("REQUEST_TOO_LARGE");
        assertThat(json.get("message").asText()).isEqualTo("요청 본문이 너무 큽니다. 최대 65536바이트까지 보낼 수 있습니다.");
    }

    private static String padded(int length) {
        return PING + " ".repeat(length - PING.length());
    }

    private Socket open(String headers, String method, String contentType) throws IOException {
        Socket socket = new Socket(InetAddress.getLoopbackAddress(), port);
        socket.setSoTimeout(5_000);
        write(socket, method + " /mcp HTTP/1.1\r\nHost: localhost\r\nContent-Type: " + contentType
                + "\r\nAccept: application/json, text/event-stream\r\n" + headers + "\r\n");
        return socket;
    }

    private static void write(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
    }

    private static void writeChunk(Socket socket, byte[] data) throws IOException {
        write(socket, Integer.toHexString(data.length) + "\r\n");
        socket.getOutputStream().write(data);
        write(socket, "\r\n");
    }

    private static String readAll(Socket socket) throws IOException {
        return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    /** 연결이 닫히기를 기다리지 않고 Content-Length 만큼만(없으면 헤더까지만) 읽는다. */
    private static String readResponse(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (!bytes.toString(StandardCharsets.UTF_8).endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) {
                return bytes.toString(StandardCharsets.UTF_8);
            }
            bytes.write(b);
        }
        for (String line : bytes.toString(StandardCharsets.UTF_8).split("\r\n")) {
            if (line.toLowerCase().startsWith("content-length:")) {
                bytes.write(in.readNBytes(Integer.parseInt(line.substring(15).trim())));
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
