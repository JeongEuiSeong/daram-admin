package com.daram.admin.sdk.telemetry;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** 배치 크기 경계에서 기록이 유실되지 않는지(플러시 루프가 초과분을 버리지 않는지) 검증한다. */
class HttpTelemetryPublisherTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Integer> batchSizes = new CopyOnWriteArrayList<>();
    private final List<String> receivedIds = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/telemetry/ingest", ex -> {
            JsonNode body = mapper.readTree(ex.getRequestBody());
            batchSizes.add(body.size());
            body.forEach(n -> receivedIds.add(n.get("correlationId").asText()));
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private HttpTelemetryPublisher publisher(int batchSize) throws IOException {
        DaramSdkProperties p = new DaramSdkProperties();
        p.setManagementUrl("http://127.0.0.1:" + server.getAddress().getPort());
        p.setEnvType(EnvironmentType.DEV);
        p.setLocalCacheDir(Files.createTempDirectory("daram-telemetry-test").toString());
        p.setTelemetryBatchSize(batchSize);
        return new HttpTelemetryPublisher(p, new DaramRestClientFactory());
    }

    private static List<String> publishAll(HttpTelemetryPublisher publisher, int count) {
        List<String> ids = IntStream.range(0, count).mapToObj(i -> "corr-" + i).toList();
        ids.forEach(id -> publisher.publish(TelemetryRecord.builder().correlationId(id).build()));
        return ids;
    }

    @Test
    void scheduledFlushSendsFullBatchWithoutDroppingTheNextRecord() throws IOException {
        HttpTelemetryPublisher publisher = publisher(2);
        List<String> ids = publishAll(publisher, 5);

        publisher.scheduledFlush(); // 2건
        publisher.scheduledFlush(); // 2건
        publisher.scheduledFlush(); // 1건

        assertThat(batchSizes).containsExactly(2, 2, 1);
        assertThat(receivedIds).containsExactlyElementsOf(ids);
    }

    @Test
    void shutdownFlushDeliversEveryBufferedRecord() throws IOException {
        HttpTelemetryPublisher publisher = publisher(3);
        List<String> ids = publishAll(publisher, 10);

        publisher.flushAndShutdown();

        assertThat(receivedIds).containsExactlyElementsOf(ids);
        assertThat(batchSizes).allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(3));
    }

    @Test
    void nonPositiveBatchSizeStillDrainsAndDoesNotHang() throws IOException {
        HttpTelemetryPublisher publisher = publisher(0);
        List<String> ids = publishAll(publisher, 3);

        assertTimeoutPreemptively(Duration.ofSeconds(5), publisher::flushAndShutdown);

        assertThat(receivedIds).containsExactlyElementsOf(ids);
    }
}
