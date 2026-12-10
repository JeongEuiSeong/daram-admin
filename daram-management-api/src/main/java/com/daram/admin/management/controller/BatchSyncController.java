package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.*;
import com.daram.admin.management.dto.BatchDto;
import com.daram.admin.management.sdkauth.SdkScopeGuard;
import com.daram.admin.management.sdkauth.SdkScopeGuard.Scope;
import com.daram.admin.management.service.BatchGovernanceService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * SDK 워커 전용 배치 동기화/락/명령/이력 보고 엔드포인트 (/api/v1/sync/batch/**).
 * 모든 엔드포인트는 진입부에서 SdkScopeGuard 로 키의 project/env 범위를 강제한다.
 */
@RestController
@RequestMapping("/api/v1/sync/batch")
@RequiredArgsConstructor
public class BatchSyncController {

    private final BatchGovernanceService batchGovernanceService;
    private final SdkScopeGuard scopeGuard;

    @PostMapping("/register")
    public ResponseEntity<Void> registerHandlers(@RequestBody BatchWorkerRegisterRequest request,
                                                 HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, request.getProjectKey(), request.getEnvType(),
                request.getInstanceId(), "batch");
        request.setProjectKey(scope.projectKey());
        request.setEnvType(scope.envType());
        batchGovernanceService.registerWorkerHandlers(request);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/configs")
    public ResponseEntity<List<BatchConfigSyncDto>> getBatchConfigs(
            @RequestParam(value = "projectKey", required = false) String projectKey,
            @RequestParam(value = "envType", required = false) EnvironmentType envType,
            HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, projectKey, envType, null, "batch");
        if (scope.projectKey() == null || scope.projectKey().isBlank() || scope.envType() == null) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(batchGovernanceService.getBatchConfigsForWorker(scope.projectKey(), scope.envType()));
    }

    @PostMapping("/commands/claim")
    public ResponseEntity<List<BatchCommandDto>> claimCommands(@RequestBody BatchDto.ClaimCommandsRequest request,
                                                               HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, request.getProjectKey(), request.getEnvType(),
                request.getInstanceId(), "batch");
        request.setProjectKey(scope.projectKey());
        request.setEnvType(scope.envType());
        return ResponseEntity.ok(batchGovernanceService.claimCommands(request));
    }

    @PostMapping("/executions/report")
    public ResponseEntity<Void> reportExecution(@RequestBody BatchExecutionReportRequest report,
                                                HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, report.getProjectKey(), report.getEnvType(),
                report.getInstanceId(), "batch");
        report.setProjectKey(scope.projectKey());
        report.setEnvType(scope.envType());
        batchGovernanceService.reportExecution(report, scope);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/locks/acquire")
    public ResponseEntity<BatchLockResponse> acquireLock(@RequestBody BatchLockRequest request,
                                                         HttpServletRequest httpRequest) {
        scopeGuard.assertLockKey(httpRequest, request.getLockKey());
        recordKeylessLock(httpRequest, request);
        return ResponseEntity.ok(batchGovernanceService.acquireLock(request));
    }

    @PostMapping("/locks/release")
    public ResponseEntity<Void> releaseLock(@RequestBody BatchLockRequest request, HttpServletRequest httpRequest) {
        scopeGuard.assertLockKey(httpRequest, request.getLockKey());
        recordKeylessLock(httpRequest, request);
        batchGovernanceService.releaseLock(request);
        return ResponseEntity.ok().build();
    }

    /** 락 요청에는 project/env 필드가 없으므로 keyless 집계용으로만 lockKey(projectKey:envType:jobKey) 접두부를 해석한다. */
    private void recordKeylessLock(HttpServletRequest httpRequest, BatchLockRequest request) {
        if (scopeGuard.principal(httpRequest).isPresent() || request.getLockKey() == null) {
            return;
        }
        String[] parts = request.getLockKey().split(":", 3);
        if (parts.length < 3) {
            return;
        }
        try {
            scopeGuard.recordKeyless(parts[0], EnvironmentType.valueOf(parts[1]), request.getInstanceId(), "batch");
        } catch (IllegalArgumentException ignored) {
            // 형식이 맞지 않는 lockKey 는 집계하지 않는다(keyless 는 기존 동작 유지).
        }
    }
}
