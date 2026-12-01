package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.*;
import com.daram.admin.management.dto.BatchDto;
import com.daram.admin.management.service.BatchGovernanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * SDK 워커 전용 배치 동기화/락/명령/이력 보고 엔드포인트 (/api/v1/sync/batch/**)
 */
@RestController
@RequestMapping("/api/v1/sync/batch")
@RequiredArgsConstructor
public class BatchSyncController {

    private final BatchGovernanceService batchGovernanceService;

    @PostMapping("/register")
    public ResponseEntity<Void> registerHandlers(@RequestBody BatchWorkerRegisterRequest request) {
        batchGovernanceService.registerWorkerHandlers(request);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/configs")
    public ResponseEntity<List<BatchConfigSyncDto>> getBatchConfigs(
            @RequestParam("projectKey") String projectKey,
            @RequestParam("envType") EnvironmentType envType) {
        return ResponseEntity.ok(batchGovernanceService.getBatchConfigsForWorker(projectKey, envType));
    }

    @PostMapping("/commands/claim")
    public ResponseEntity<List<BatchCommandDto>> claimCommands(@RequestBody BatchDto.ClaimCommandsRequest request) {
        return ResponseEntity.ok(batchGovernanceService.claimCommands(request));
    }

    @PostMapping("/executions/report")
    public ResponseEntity<Void> reportExecution(@RequestBody BatchExecutionReportRequest report) {
        batchGovernanceService.reportExecution(report);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/locks/acquire")
    public ResponseEntity<BatchLockResponse> acquireLock(@RequestBody BatchLockRequest request) {
        return ResponseEntity.ok(batchGovernanceService.acquireLock(request));
    }

    @PostMapping("/locks/release")
    public ResponseEntity<Void> releaseLock(@RequestBody BatchLockRequest request) {
        batchGovernanceService.releaseLock(request);
        return ResponseEntity.ok().build();
    }
}
