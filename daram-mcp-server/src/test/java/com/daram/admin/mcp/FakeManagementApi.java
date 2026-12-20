package com.daram.admin.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 임의 포트의 모의 관리 서버. 실제 소켓으로 받으므로 헤더와 URL 인코딩을 도착한 그대로 본다. */
class FakeManagementApi implements AutoCloseable {

    interface Responder {
        void respond(HttpExchange exchange) throws IOException;
    }

    record Received(String path, String rawQuery, Map<String, String> query, List<String> authorization,
                    List<String> forwardedFor) {
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile Responder responder;

    FakeManagementApi() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        reset();
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            received.add(toReceived(exchange));
            try (exchange) {
                responder.respond(exchange);
            }
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<Received> received() {
        return received;
    }

    Received onlyRequest() {
        if (received.size() != 1) {
            throw new AssertionError("요청 1건을 기대했지만 " + received.size() + "건");
        }
        return received.get(0);
    }

    void reset() {
        received.clear();
        respond(200, "{\"ok\":true}");
    }

    void respond(int status, String body) {
        responder = exchange -> send(exchange, status, body);
    }

    void respond(Responder custom) {
        responder = custom;
    }

    static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private static Received toReceived(HttpExchange exchange) {
        String raw = exchange.getRequestURI().getRawQuery();
        Map<String, String> query = new LinkedHashMap<>();
        if (raw != null) {
            for (String pair : raw.split("&")) {
                String[] kv = pair.split("=", 2);
                // 서블릿 컨테이너와 같은 규칙: 인코딩되지 않은 + 는 공백이 된다
                query.put(kv[0], URLDecoder.decode(kv.length > 1 ? kv[1] : "", StandardCharsets.UTF_8));
            }
        }
        return new Received(exchange.getRequestURI().getPath(), raw, query,
                exchange.getRequestHeaders().getOrDefault("Authorization", List.of()),
                exchange.getRequestHeaders().getOrDefault("X-Forwarded-For", List.of()));
    }
}
