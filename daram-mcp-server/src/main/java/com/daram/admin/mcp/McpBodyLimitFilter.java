package com.daram.admin.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 본문 크기 제한. SDK 는 본문 전체를 문자열로 읽으므로 그 전에 한도까지만 읽어 넘긴다.
 * 길이를 크게 알린 요청은 읽지 않고, chunked 요청은 한도를 1바이트 넘는 순간 413 으로 끝낸다.
 */
class McpBodyLimitFilter extends OncePerRequestFilter {

    private final int maxBytes;

    McpBodyLimitFilter(DataSize limit) {
        this.maxBytes = Math.toIntExact(limit.toBytes());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBytes) {
            rejectTooLarge(response);
            return;
        }
        byte[] body;
        try {
            body = request.getInputStream().readNBytes(maxBytes + 1);
        } catch (IOException e) {
            response.setHeader(HttpHeaders.CONNECTION, "close");
            ErrorResponses.write(response, 400, "INVALID_BODY", "요청 본문을 읽을 수 없습니다.");
            return;
        }
        if (body.length > maxBytes) {
            rejectTooLarge(response);
            return;
        }
        chain.doFilter(new BufferedBodyRequest(request, body), response);
    }

    private void rejectTooLarge(HttpServletResponse response) throws IOException {
        // 남은 본문을 다음 요청으로 재사용하지 않도록 연결을 끊는다
        response.setHeader(HttpHeaders.CONNECTION, "close");
        ErrorResponses.write(response, 413, "REQUEST_TOO_LARGE",
                "요청 본문이 너무 큽니다. 최대 " + maxBytes + "바이트까지 보낼 수 있습니다.");
    }

    private static class BufferedBodyRequest extends HttpServletRequestWrapper {

        private final ServletInputStream input;

        BufferedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.input = new BufferedInput(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return input;
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(input,
                    encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
        }
    }

    private static class BufferedInput extends ServletInputStream {

        private final ByteArrayInputStream bytes;

        BufferedInput(byte[] body) {
            this.bytes = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return bytes.read();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            return bytes.read(b, off, len);
        }

        @Override
        public boolean isFinished() {
            return bytes.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException("비동기 읽기는 쓰지 않는다");
        }
    }
}
