package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.SecretEntity;
import com.daram.admin.management.repository.SecretRepository;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/secrets")
@RequiredArgsConstructor
public class SecretController {

    private final SecretRepository secretRepository;
    private final DbEnvelopeSecretProvider secretProvider;
    private final AuditLogService auditLogService;

    @GetMapping("/{projectKey}/{envType}")
    public List<SecretSummaryResponse> listSecrets(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType) {
        return secretRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .stream()
                .map(s -> new SecretSummaryResponse(
                        s.getRefId(), s.getProjectKey(), s.getEnvType(), s.getSecretKey(), s.getProviderType().name(), "********"))
                .toList();
    }

    @PostMapping("/{projectKey}/{envType}")
    public ResponseEntity<SecretSummaryResponse> createOrUpdateSecret(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @RequestBody CreateSecretRequest request,
            @RequestHeader(name = "X-Operator", defaultValue = "admin") String operator) {
        String refId = secretProvider.storeSecret(projectKey, envType, request.getSecretKey(), request.getPlainValue());
        auditLogService.log("UPDATE_SECRET", "Secret", refId, operator, "Secret key: " + request.getSecretKey());
        return ResponseEntity.ok(new SecretSummaryResponse(
                refId, projectKey, envType, request.getSecretKey(), "DB_ENCRYPTED", "********"));
    }

    @DeleteMapping("/{projectKey}/{envType}/{refId}")
    public ResponseEntity<Void> deleteSecret(
            @PathVariable("projectKey") String projectKey,
            @PathVariable("envType") EnvironmentType envType,
            @PathVariable("refId") String refId,
            @RequestHeader(name = "X-Operator", defaultValue = "admin") String operator) {
        secretRepository.findByRefId(refId).ifPresent(sec -> {
            secretRepository.delete(sec);
            auditLogService.log("DELETE_SECRET", "Secret", refId, operator, "Deleted secret key: " + sec.getSecretKey());
        });
        return ResponseEntity.noContent().build();
    }

    @Data
    public static class CreateSecretRequest {
        private String secretKey;
        private String plainValue;
    }

    public record SecretSummaryResponse(
            String refId, String projectKey, EnvironmentType envType, String secretKey, String providerType, String maskedValue
    ) {}
}
