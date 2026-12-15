package com.daram.admin.sdk.batch;

import com.daram.admin.common.enums.BatchExecutionStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.BatchExecutionReportRequest;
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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 관리 서버가 잠시 응답하지 못해도 배치 실행 결과 보고가 버려지지 않고 다시 전송되는지 검증한다. */
class DaramBatchClientReportRetryTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger responseStatus = new AtomicInteger(200);
    /** 서버가 받아들인(200) 보고: "executionId:status" */
    private final List<String> accepted = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/sync/batch/executions/report", ex -> {
            JsonNode body = mapper.readTree(ex.getRequestBody());
            int status = responseStatus.get();
            if (status == 200) {
                accepted.add(body.get("executionId").asText() + ":" + body.get("status").asText());
            }
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private DaramBatchClient client(int pendingMax) {
        DaramSdkProperties p = new DaramSdkProperties();
        p.setManagementUrl("http://127.0.0.1:" + server.getAddress().getPort());
        p.setEnvType(EnvironmentType.DEV);
        p.getBatch().setPendingReportMax(pendingMax);
        return new DaramBatchClient(p, new DaramRestClientFactory());
    }

    private static BatchExecutionReportRequest report(String executionId, BatchExecutionStatus status) {
        return BatchExecutionReportRequest.builder().executionId(executionId).status(status).build();
    }

    @Test
    void failedReportIsKeptAndOnlyLatestStateIsResent() {
        DaramBatchClient client = client(500);
        responseStatus.set(503);
        client.reportExecution(report("exec-1", BatchExecutionStatus.RUNNING));
        client.reportExecution(report("exec-1", BatchExecutionStatus.COMPLETED));
        assertThat(client.pendingReportCount()).isEqualTo(1);

        responseStatus.set(200);
        client.retryPendingReports();

        assertThat(accepted).containsExactly("exec-1:COMPLETED");
        assertThat(client.pendingReportCount()).isZero();
    }

    @Test
    void pendingTerminalReportIsNotReplacedByLaterHeartbeat() {
        DaramBatchClient client = client(500);
        responseStatus.set(503);
        client.reportExecution(report("exec-1", BatchExecutionStatus.FAILED));
        client.reportExecution(report("exec-1", BatchExecutionStatus.RUNNING));

        responseStatus.set(200);
        client.retryPendingReports();

        assertThat(accepted).containsExactly("exec-1:FAILED");
    }

    @Test
    void laterSuccessfulReportClearsOlderPendingOne() {
        DaramBatchClient client = client(500);
        responseStatus.set(503);
        client.reportExecution(report("exec-1", BatchExecutionStatus.RUNNING));

        responseStatus.set(200);
        client.reportExecution(report("exec-1", BatchExecutionStatus.RUNNING));

        assertThat(client.pendingReportCount()).isZero();
    }

    @Test
    void clientErrorIsNotRetried() {
        DaramBatchClient client = client(500);
        responseStatus.set(400);
        client.reportExecution(report("exec-1", BatchExecutionStatus.COMPLETED));

        assertThat(client.pendingReportCount()).isZero();
    }

    @Test
    void pendingLimitEvictsRunningBeforeTerminalReports() {
        DaramBatchClient client = client(2);
        responseStatus.set(503);
        client.reportExecution(report("exec-1", BatchExecutionStatus.COMPLETED));
        client.reportExecution(report("exec-2", BatchExecutionStatus.RUNNING));
        client.reportExecution(report("exec-3", BatchExecutionStatus.COMPLETED));

        responseStatus.set(200);
        client.retryPendingReports();

        assertThat(accepted).containsExactlyInAnyOrder("exec-1:COMPLETED", "exec-3:COMPLETED");
    }

    @Test
    void retryStopsAtFirstFailureAndKeepsTheRest() {
        DaramBatchClient client = client(500);
        responseStatus.set(503);
        client.reportExecution(report("exec-1", BatchExecutionStatus.COMPLETED));
        client.reportExecution(report("exec-2", BatchExecutionStatus.COMPLETED));

        client.retryPendingReports();

        assertThat(client.pendingReportCount()).isEqualTo(2);
    }
}
