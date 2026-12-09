package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.service.ApprovalService;
import com.daram.admin.management.service.DraftService;
import com.daram.admin.management.service.PublishService;
import com.daram.admin.management.service.validator.StaticValidationService.ValidationResult;
import com.daram.admin.management.security.SessionUsers;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/configs/{projectKey}/{envType}")
@RequiredArgsConstructor
public class ConfigurationController {

    private final DraftService draftService;
    private final ApprovalService approvalService;
    private final PublishService publishService;
    private final ConfigurationSnapshotRepository snapshotRepository;
    private final AuditLogService auditLogService;

    @GetMapping("/draft")
    public ResponseEntity<ConfigurationDraftEntity> getDraft(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType) {
        ConfigurationDraftEntity draft = draftService.getDraft(projectKey, envType);
        return draft != null ? ResponseEntity.ok(draft) : ResponseEntity.notFound().build();
    }

    @PostMapping("/draft")
    public ResponseEntity<ConfigurationDraftEntity> saveDraft(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @RequestBody ConfigurationSnapshot snapshot,
            HttpServletRequest request) {
        String operator = SessionUsers.currentUsername(request);
        ConfigurationDraftEntity draft = draftService.saveOrUpdateDraft(projectKey, envType, snapshot, operator);
        auditLogService.log("SAVE_DRAFT", "Draft", projectKey + ":" + envType, operator, "Draft updated");
        return ResponseEntity.ok(draft);
    }

    @PostMapping("/validate")
    public ResponseEntity<ValidationResult> validateDraft(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType) {
        ValidationResult result = draftService.validateDraft(projectKey, envType);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/request-approval")
    public ResponseEntity<ConfigurationDraftEntity> requestApproval(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            HttpServletRequest request) {
        String operator = SessionUsers.currentUsername(request);
        ConfigurationDraftEntity draft = approvalService.requestApproval(projectKey, envType, operator);
        auditLogService.log("REQUEST_APPROVAL", "Draft", projectKey + ":" + envType, operator, "Requested approval for PROD");
        return ResponseEntity.ok(draft);
    }

    @PostMapping("/approve")
    public ResponseEntity<?> approve(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            HttpServletRequest request) {
        String approver = SessionUsers.currentUsername(request);
        try {
            ConfigurationDraftEntity draft = approvalService.approve(projectKey, envType, approver);
            auditLogService.log("APPROVE_DRAFT", "Draft", projectKey + ":" + envType, approver, "Approved configuration");
            return ResponseEntity.ok(draft);
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/reject")
    public ResponseEntity<?> reject(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest request) {
        String approver = SessionUsers.currentUsername(request);
        String reason = body != null && body.get("reason") != null ? body.get("reason").trim() : "";
        if (reason.isEmpty()) {
            // 반려 사유는 작성자 피드백 + 감사 추적의 핵심 근거이므로 필수
            return ResponseEntity.badRequest().body(Map.of("message", "반려 사유를 입력해야 합니다."));
        }
        try {
            ConfigurationDraftEntity draft = approvalService.reject(projectKey, envType, approver, reason);
            auditLogService.log("REJECT_DRAFT", "Draft", projectKey + ":" + envType, approver, "Rejected: " + reason);
            return ResponseEntity.ok(draft);
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/publish")
    public ResponseEntity<ConfigurationSnapshotEntity> publish(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            HttpServletRequest request) {
        String operator = SessionUsers.currentUsername(request);
        ConfigurationSnapshotEntity snapshot = publishService.publish(projectKey, envType, operator);
        auditLogService.log("PUBLISH_SNAPSHOT", "Snapshot", snapshot.getSnapshotId(), operator,
                "Published version " + snapshot.getVersion());
        return ResponseEntity.ok(snapshot);
    }

    @PostMapping("/rollback/{targetVersion}")
    public ResponseEntity<ConfigurationSnapshotEntity> rollback(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("targetVersion") Long targetVersion,
            HttpServletRequest request) {
        String operator = SessionUsers.currentUsername(request);
        ConfigurationSnapshotEntity snapshot = publishService.rollback(projectKey, envType, targetVersion, operator);
        auditLogService.log("ROLLBACK_SNAPSHOT", "Snapshot", snapshot.getSnapshotId(), operator,
                "Rolled back to target version " + targetVersion + ", new version " + snapshot.getVersion());
        return ResponseEntity.ok(snapshot);
    }

    @GetMapping("/snapshots")
    public List<ConfigurationSnapshotEntity> listSnapshots(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType) {
        return snapshotRepository.findByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType);
    }

    @GetMapping("/snapshots/latest")
    public ResponseEntity<ConfigurationSnapshotEntity> getLatestSnapshot(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType) {
        return snapshotRepository.findTopByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
