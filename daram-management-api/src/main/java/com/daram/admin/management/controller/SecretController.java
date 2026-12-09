package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.SecretEntity;
import com.daram.admin.management.repository.SecretRepository;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import lombok.Data;
import com.daram.admin.management.security.SessionUsers;
import jakarta.servlet.http.HttpServletRequest;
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
            HttpServletRequest httpRequest) {
        String operator = SessionUsers.currentUsername(httpRequest);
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
            HttpServletRequest httpRequest) {
        String operator = SessionUsers.currentUsername(httpRequest);
        // 경로의 projectKey/envType로 범위를 한정한다(타 프로젝트 refId 삭제 IDOR 차단).
        // 불일치와 미존재는 동일하게 404로 응답해 존재 여부를 노출하지 않는다.
        return secretRepository.findByRefIdAndProjectKeyAndEnvType(refId, projectKey, envType)
                .map(sec -> {
                    secretRepository.delete(sec);
                    auditLogService.log("DELETE_SECRET", "Secret", refId, operator, "Deleted secret key: " + sec.getSecretKey());
                    return ResponseEntity.noContent().<Void>build();
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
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
