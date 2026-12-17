package com.daram.admin.sdk.config;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.sdk.auth.SdkSecretResolver;
import com.daram.admin.sdk.batch.DaramBatchClient;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.sync.ConfigurationSyncClient;
import com.daram.admin.sdk.telemetry.HttpTelemetryPublisher;
import com.daram.admin.sdk.telemetry.TelemetryRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class DaramRestClientFactoryTest {

    private static final String HEADER = "X-Daram-Client-Key";
    private static final String SECRET_KEY = "dsk_live_super-secret-key-12345";

    private HttpServer server;
    private final Map<String, String> headerByPath = new ConcurrentHashMap<>();
    private final Map<String, String> contentTypeByPath = new ConcurrentHashMap<>();
    private final Map<String, String> acceptByPath = new ConcurrentHashMap<>();
    private final AtomicInteger ingestCalls = new AtomicInteger();
    private volatile int ingestStatus = 200;
    private volatile int otherStatus = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            String h = ex.getRequestHeaders().getFirst(HEADER);
            headerByPath.put(path, h == null ? "<none>" : h);
            contentTypeByPath.put(path, String.valueOf(ex.getRequestHeaders().getFirst("Content-Type")));
            acceptByPath.put(path, String.valueOf(ex.getRequestHeaders().getFirst("Accept")));
            int status = 200;
            byte[] body = "{}".getBytes();
            if (path.equals("/api/v1/telemetry/ingest")) {
                ingestCalls.incrementAndGet();
                status = ingestStatus;
                body = new byte[0];
            } else if (otherStatus != 200) {
                status = otherStatus;
                body = new byte[0];
            } else if (path.contains("/configs") || path.contains("/claim")) {
                body = "[]".getBytes();
            }
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private DaramSdkProperties props(String key) throws IOException {
        DaramSdkProperties p = new DaramSdkProperties();
        p.setManagementUrl("http://127.0.0.1:" + server.getAddress().getPort());
        p.setEnvType(EnvironmentType.DEV);
        p.setLocalCacheDir(Files.createTempDirectory("daram-test").toString());
        p.setClientKey(key);
        return p;
    }

    @Test
    void sendsAndRequestsJsonEvenWhenXmlConverterIsOnClasspath() throws IOException {
        DaramBatchClient batch = new DaramBatchClient(props(SECRET_KEY), new DaramRestClientFactory());

        batch.registerHandlers("inst-1", List.of("job"));
        batch.claimCommands("inst-1", List.of("job"));
        batch.tryAcquireLock("lock", "inst-1", 60);
        batch.releaseLock("lock", "inst-1");
        batch.fetchBatchConfigs();

        for (String path : List.of("register", "commands/claim", "locks/acquire", "locks/release")) {
            assertThat(contentTypeByPath.get("/api/v1/sync/batch/" + path)).as(path).isEqualTo("application/json");
        }
        assertThat(acceptByPath.get("/api/v1/sync/batch/locks/acquire")).isEqualTo("application/json");
        assertThat(acceptByPath.get("/api/v1/sync/batch/configs")).isEqualTo("application/json");
    }

    private static ObjectMapper mapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.findAndRegisterModules();
        return mapper;
    }

    @Test
    void headerAddedWhenKeySet() throws IOException {
        RestClient c = new DaramRestClientFactory().create(props(SECRET_KEY));
        c.get().uri("/ping").retrieve().toBodilessEntity();
        assertThat(headerByPath.get("/ping")).isEqualTo(SECRET_KEY);
    }

    @Test
    void headerOmittedWhenBlank() throws IOException {
        for (String blank : new String[]{null, "", "   "}) {
            headerByPath.clear();
            RestClient c = new DaramRestClientFactory().create(props(blank));
            c.get().uri("/ping").retrieve().toBodilessEntity();
            assertThat(headerByPath.get("/ping")).isEqualTo("<none>");
        }
    }

    @Test
    void allFourClientsSendHeader() throws IOException {
        DaramSdkProperties p = props(SECRET_KEY);
        DaramRestClientFactory factory = new DaramRestClientFactory();

        new ConfigurationSyncClient(new LocalSnapshotStore(p, mapper()), p, factory).sendHeartbeat();
        new SdkSecretResolver(p, factory).resolve("ref-1");
        new DaramBatchClient(p, factory).fetchBatchConfigs();
        HttpTelemetryPublisher publisher = new HttpTelemetryPublisher(p, factory);
        publisher.publish(new TelemetryRecord());
        publisher.scheduledFlush();

        assertThat(headerByPath.get("/api/v1/sync/heartbeat")).isEqualTo(SECRET_KEY);
        assertThat(headerByPath.get("/api/v1/sync/secret/ref-1")).isEqualTo(SECRET_KEY);
        assertThat(headerByPath.get("/api/v1/sync/batch/configs")).isEqualTo(SECRET_KEY);
        assertThat(headerByPath.get("/api/v1/telemetry/ingest")).isEqualTo(SECRET_KEY);
    }

    @Test
    void telemetryDroppedOn403(CapturedOutput output) throws IOException {
        for (int status : new int[]{403, 401}) {
            ingestCalls.set(0);
            ingestStatus = status;
            HttpTelemetryPublisher publisher = new HttpTelemetryPublisher(props(SECRET_KEY), new DaramRestClientFactory());
            publisher.publish(new TelemetryRecord());
            publisher.publish(new TelemetryRecord());
            publisher.scheduledFlush();
            publisher.scheduledFlush();
            publisher.flushAndShutdown();
            assertThat(ingestCalls.get()).as("no resend after " + status).isEqualTo(1);
            assertThat(output.getAll()).contains("droppedSinceLastLog=2").contains("status=" + status);
        }
        assertThat(output.getAll()).contains("ERROR");
    }

    @Test
    void telemetryDropErrorIsRateLimitedToOncePerMinute(CapturedOutput output) throws IOException {
        ingestStatus = 403;
        HttpTelemetryPublisher publisher = new HttpTelemetryPublisher(props(SECRET_KEY), new DaramRestClientFactory());
        for (int i = 0; i < 3; i++) {
            publisher.publish(new TelemetryRecord());
            publisher.scheduledFlush();
        }
        assertThat(ingestCalls.get()).as("every batch still dropped, never resent").isEqualTo(3);
        String all = output.getAll();
        assertThat(all.split("Management server rejected SDK request", -1).length - 1).isEqualTo(1);
        assertThat(all).contains("droppedSinceLastLog=1").doesNotContain(SECRET_KEY);
    }

    @Test
    void warnsOnceWhenKeyMissing(CapturedOutput output) throws IOException {
        DaramRestClientFactory factory = new DaramRestClientFactory();
        factory.create(props(null));
        factory.create(props(" "));
        String msg = "daram.sdk.client-key 미설정: 관리 서버가 ENFORCE 모드면 연동이 거부됩니다";
        assertThat(output.getAll().split(Pattern.quote(msg), -1).length - 1).isEqualTo(1);
    }

    @Test
    void syncRejectedOn401LogsErrorAndKeepsCache(CapturedOutput output) throws IOException {
        DaramSdkProperties p = props(SECRET_KEY);
        LocalSnapshotStore store = new LocalSnapshotStore(p, mapper());
        long before = store.getCurrentVersion();
        otherStatus = 401;
        ConfigurationSyncClient client = new ConfigurationSyncClient(store, p, new DaramRestClientFactory());
        client.syncSnapshot();
        client.pollVersion();
        client.sendHeartbeat();
        assertThat(store.getCurrentVersion()).isEqualTo(before);
        assertThat(output.getAll()).contains("ERROR").contains("call=sync/snapshot").contains("status=401")
                .contains("daram.sdk.client-key").doesNotContain(SECRET_KEY);
        // rate-limited: one ERROR for three rejected calls
        assertThat(output.getAll().split("Management server rejected SDK request", -1).length - 1).isEqualTo(1);
    }

    @Test
    void secretAndBatchRejectedOn403LogError(CapturedOutput output) throws IOException {
        DaramSdkProperties p = props(SECRET_KEY);
        otherStatus = 403;
        assertThat(new SdkSecretResolver(p, new DaramRestClientFactory()).resolve("ref-1")).isNull();
        DaramBatchClient batch = new DaramBatchClient(p, new DaramRestClientFactory());
        assertThat(batch.fetchBatchConfigs()).isNull();
        assertThat(batch.claimCommands("i", List.of("job"))).isEmpty();
        assertThat(output.getAll()).contains("call=sync/secret").contains("call=batch/configs").contains("status=403")
                .doesNotContain(SECRET_KEY);
    }

    @Test
    void nonAuthFailureDoesNotLogAuthError(CapturedOutput output) throws IOException {
        otherStatus = 500;
        new ConfigurationSyncClient(new LocalSnapshotStore(props(SECRET_KEY), mapper()), props(SECRET_KEY),
                new DaramRestClientFactory()).sendHeartbeat();
        assertThat(output.getAll()).doesNotContain("Management server rejected SDK request");
    }

    @Test
    void clientKeyNotLogged(CapturedOutput output) throws IOException {
        DaramSdkProperties p = props(SECRET_KEY);
        assertThat(p.toString()).doesNotContain(SECRET_KEY);
        ingestStatus = 403;
        otherStatus = 401;
        HttpTelemetryPublisher publisher = new HttpTelemetryPublisher(p, new DaramRestClientFactory());
        publisher.publish(new TelemetryRecord());
        publisher.scheduledFlush();
        ConfigurationSyncClient sync = new ConfigurationSyncClient(new LocalSnapshotStore(p, mapper()), p, new DaramRestClientFactory());
        sync.syncSnapshot();
        sync.pollVersion();
        sync.sendHeartbeat();
        new SdkSecretResolver(p, new DaramRestClientFactory()).resolve("ref-1");
        DaramBatchClient batch = new DaramBatchClient(p, new DaramRestClientFactory());
        batch.fetchBatchConfigs();
        batch.registerHandlers("i", List.of("job"));
        assertThat(output.getAll()).doesNotContain(SECRET_KEY);
    }
}
