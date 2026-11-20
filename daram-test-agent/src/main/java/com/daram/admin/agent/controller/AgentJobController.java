package com.daram.admin.agent.controller;

import com.daram.admin.agent.service.ConnectivityDiagnosticService;
import com.daram.admin.agent.service.ConnectivityDiagnosticService.DiagnosticResult;
import com.daram.admin.agent.service.TestExecutionService;
import com.daram.admin.agent.service.TestExecutionService.TestExecutionRequest;
import com.daram.admin.agent.service.TestExecutionService.TestExecutionResult;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/agent")
@RequiredArgsConstructor
public class AgentJobController {

    private final ConnectivityDiagnosticService diagnosticService;
    private final TestExecutionService testExecutionService;

    @Value("${daram.agent.agent-id:agent-default}")
    private String agentId;

    @Value("${daram.agent.network-zone:INTERNAL}")
    private String networkZone;

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "agentId", agentId,
                "networkZone", networkZone,
                "status", "HEALTHY"
        ));
    }

    @PostMapping("/diagnose")
    public ResponseEntity<DiagnosticResult> diagnose(
            @RequestParam("targetUrl") String targetUrl,
            @RequestParam(name = "timeoutMs", defaultValue = "3000") int timeoutMs) {
        DiagnosticResult result = diagnosticService.diagnose(targetUrl, timeoutMs);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/execute")
    public ResponseEntity<TestExecutionResult> execute(@RequestBody TestExecutionRequest request) {
        TestExecutionResult result = testExecutionService.runTest(request);
        return ResponseEntity.ok(result);
    }
}
