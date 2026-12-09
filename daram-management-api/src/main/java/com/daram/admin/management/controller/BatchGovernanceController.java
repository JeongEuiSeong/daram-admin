package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.dto.BatchDto;
import com.daram.admin.management.security.project.ProjectAgnostic;
import com.daram.admin.management.service.AuthService;
import com.daram.admin.management.service.BatchGovernanceService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchGovernanceController {

    private final BatchGovernanceService batchGovernanceService;

    @GetMapping("/{projectKey}/{envType}")
    public ResponseEntity<List<BatchDto.BatchJobResponse>> listJobs(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType) {
        return ResponseEntity.ok(batchGovernanceService.listJobs(projectKey, envType));
    }

    @PostMapping("/{projectKey}/{envType}")
    public ResponseEntity<?> createJob(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @RequestBody BatchDto.CreateBatchJobRequest request,
            HttpSession session) {
        try {
            BatchDto.BatchJobResponse created = batchGovernanceService.createJob(
                    projectKey, envType, request, resolveOperator(session));
            return ResponseEntity.ok(created);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PutMapping("/{projectKey}/{envType}/{jobKey}")
    public ResponseEntity<?> updateJob(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("jobKey") String jobKey,
            @RequestBody BatchDto.UpdateBatchJobRequest request,
            HttpSession session) {
        try {
            BatchDto.BatchJobResponse updated = batchGovernanceService.updateJob(
                    projectKey, envType, jobKey, request, resolveOperator(session));
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PatchMapping("/{projectKey}/{envType}/{jobKey}/toggle")
    public ResponseEntity<?> toggleJob(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("jobKey") String jobKey,
            @RequestBody(required = false) BatchDto.ToggleBatchRequest request,
            HttpSession session) {
        try {
            String reason = request != null ? request.getReason() : null;
            BatchDto.BatchJobResponse toggled = batchGovernanceService.toggleJob(
                    projectKey, envType, jobKey, reason, resolveOperator(session));
            return ResponseEntity.ok(toggled);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @DeleteMapping("/{projectKey}/{envType}/{jobKey}")
    public ResponseEntity<?> deleteJob(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("jobKey") String jobKey,
            HttpSession session) {
        try {
            batchGovernanceService.deleteJob(projectKey, envType, jobKey, resolveOperator(session));
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/{projectKey}/{envType}/{jobKey}/trigger")
    public ResponseEntity<?> triggerJob(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("jobKey") String jobKey,
            @RequestBody(required = false) BatchDto.TriggerBatchRequest request,
            HttpSession session) {
        try {
            String commandId = batchGovernanceService.triggerJob(
                    projectKey, envType, jobKey, request, resolveOperator(session));
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "commandId", commandId,
                    "message", "수동 실행 명령이 큐에 등록되었습니다. 활성 워커가 곧 실행을 시작합니다."
            ));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/{projectKey}/{envType}/executions/{executionId}/stop")
    public ResponseEntity<?> stopExecution(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("executionId") String executionId,
            HttpSession session) {
        try {
            String commandId = batchGovernanceService.stopExecution(
                    projectKey, envType, executionId, resolveOperator(session));
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "commandId", commandId,
                    "message", "중단 명령이 워커로 전달되었습니다."
            ));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @GetMapping("/{projectKey}/{envType}/executions")
    public ResponseEntity<List<BatchDto.BatchExecutionSummary>> listExecutions(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @RequestParam(name = "jobKey", required = false) String jobKey,
            @RequestParam(name = "limit", defaultValue = "30") int limit) {
        return ResponseEntity.ok(batchGovernanceService.listExecutions(projectKey, envType, jobKey, limit));
    }

    @ProjectAgnostic
    @GetMapping("/cron-preview")
    public ResponseEntity<BatchDto.CronPreviewResponse> previewCron(
            @RequestParam(name = "cron", required = false) String cron) {
        return ResponseEntity.ok(batchGovernanceService.previewCron(cron));
    }

    private String resolveOperator(HttpSession session) {
        if (session != null) {
            AuthDto.LoginSuccessResponse user =
                    (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY);
            if (user != null) {
                return user.getUsername();
            }
        }
        return "system";
    }
}
