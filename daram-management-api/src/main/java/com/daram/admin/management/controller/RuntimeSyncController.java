package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.domain.SecretEntity;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.repository.SecretRepository;
import com.daram.admin.management.sdkauth.SdkPrincipal;
import com.daram.admin.management.sdkauth.SdkScopeGuard;
import com.daram.admin.management.sdkauth.SdkScopeGuard.Scope;
import com.daram.admin.management.service.PolicyKeyListCodec;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/sync")
@RequiredArgsConstructor
@Slf4j
public class RuntimeSyncController {

    private final ConfigurationSnapshotRepository snapshotRepository;
    private final RuntimeInstanceRepository instanceRepository;
    private final DbEnvelopeSecretProvider secretProvider;
    private final SecretRepository secretRepository;
    private final SdkScopeGuard scopeGuard;
    private final ObjectMapper objectMapper;
    private final PolicyKeyListCodec policyKeyCodec;

    /**
     * SDK가 기동 또는 업데이트 시 최신 불변 스냅샷을 조회
     */
    @GetMapping("/snapshot")
    public ResponseEntity<ConfigurationSnapshot> getLatestSnapshot(
            @RequestParam(value = "projectKey", required = false) String projectKey,
            @RequestParam(value = "envType", required = false) EnvironmentType envType,
            HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, projectKey, envType, null, "snapshot");
        if (isIncomplete(scope)) {
            return ResponseEntity.badRequest().build();
        }
        Optional<ConfigurationSnapshotEntity> entityOpt = snapshotRepository
                .findTopByProjectKeyAndEnvTypeOrderByVersionDesc(scope.projectKey(), scope.envType());

        if (entityOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        try {
            ConfigurationSnapshot snapshot = objectMapper.readValue(
                    entityOpt.get().getContentJson(), ConfigurationSnapshot.class);
            snapshot.setSnapshotId(entityOpt.get().getSnapshotId());
            snapshot.setVersion(entityOpt.get().getVersion());
            snapshot.setSnapshotHash(entityOpt.get().getSnapshotHash());
            return ResponseEntity.ok(snapshot);
        } catch (Exception e) {
            log.error("Failed to deserialize snapshot JSON", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * SDK의 Polling용 엔드포인트: 최신 버전 번호와 해시를 가볍게 반환
     */
    @GetMapping("/version")
    public ResponseEntity<SyncVersionResponse> getLatestVersion(
            @RequestParam(value = "projectKey", required = false) String projectKey,
            @RequestParam(value = "envType", required = false) EnvironmentType envType,
            HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, projectKey, envType, null, "version");
        if (isIncomplete(scope)) {
            return ResponseEntity.badRequest().build();
        }
        Optional<ConfigurationSnapshotEntity> entityOpt = snapshotRepository
                .findTopByProjectKeyAndEnvTypeOrderByVersionDesc(scope.projectKey(), scope.envType());

        return entityOpt
                .map(entity -> ResponseEntity.ok(new SyncVersionResponse(
                        entity.getProjectKey(),
                        entity.getEnvType(),
                        entity.getVersion(),
                        entity.getSnapshotHash(),
                        entity.getPublishedAt().toEpochMilli())))
                .orElseGet(() -> ResponseEntity.ok(
                        new SyncVersionResponse(scope.projectKey(), scope.envType(), 0L, null, 0L)));
    }

    /**
     * SDK 인스턴스 하트비트 및 적용 버전 보고
     */
    @PostMapping("/heartbeat")
    public ResponseEntity<Void> heartbeat(@RequestBody HeartbeatRequest request, HttpServletRequest httpRequest) {
        Scope scope = scopeGuard.resolve(httpRequest, request.getProjectKey(), request.getEnvType(),
                request.getInstanceId(), "heartbeat");
        Optional<RuntimeInstanceEntity> existingOpt = instanceRepository.findByInstanceId(request.getInstanceId());
        // 키 인증 요청은 다른 project/env 소유 instanceId 행을 덮어쓸 수 없다(403, 행은 그대로).
        existingOpt.ifPresent(existing -> scope.assertOwns(existing.getProjectKey(), existing.getEnvType()));
        RuntimeInstanceEntity instance = existingOpt.orElseGet(() -> RuntimeInstanceEntity.builder()
                .instanceId(request.getInstanceId())
                .projectKey(scope.projectKey())
                .envType(scope.envType())
                .build());

        instance.setIpAddress(request.getIpAddress());
        instance.setCurrentSnapshotVersion(request.getCurrentVersion());
        instance.setStatus("ACTIVE");
        instance.setLastHeartbeatAt(Instant.now());
        // null(필드 생략)도 그대로 덮어써서, 구버전 SDK로 롤백하면 이전 보고가 지워진다.
        instance.setDeclaredPolicyKeysJson(
                policyKeyCodec.encode(request.getDeclaredPolicyKeys(), request.getInstanceId()));
        instance.setFallbackPolicyKeysJson(
                policyKeyCodec.encode(request.getFallbackPolicyKeys(), request.getInstanceId()));
        if (scope.authenticated()) {
            instance.setClientName(scope.clientName());
        }
        instanceRepository.save(instance);

        return ResponseEntity.ok().build();
    }

    /**
     * SDK 전용 시크릿 복호화 조회.
     * 키 인증 요청은 키의 project/env 범위 안에서만 찾는다. 범위 밖이면 존재 여부를 숨기기 위해 404다.
     * 키 없는(PERMISSIVE) 요청은 기존처럼 refId 로 찾되, 소유 project/env 로 keyless 집계를 남긴다.
     */
    @GetMapping("/secret/{refId}")
    public ResponseEntity<SecretResolveResponse> resolveSecret(@PathVariable("refId") String refId,
                                                               HttpServletRequest httpRequest) {
        Optional<SdkPrincipal> principal = scopeGuard.principal(httpRequest);
        String projectKey;
        EnvironmentType envType;
        if (principal.isPresent()) {
            projectKey = principal.get().projectKey();
            envType = principal.get().envType();
        } else {
            Optional<SecretEntity> owner = secretRepository.findByRefId(refId);
            if (owner.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            projectKey = owner.get().getProjectKey();
            envType = owner.get().getEnvType();
            scopeGuard.recordKeyless(projectKey, envType, null, "secret");
        }
        try {
            String plainValue = secretProvider.resolveSecret(projectKey, envType, refId);
            return ResponseEntity.ok(new SecretResolveResponse(refId, plainValue));
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
    }

    private static boolean isIncomplete(Scope scope) {
        return scope.projectKey() == null || scope.projectKey().isBlank() || scope.envType() == null;
    }

    public record SyncVersionResponse(
            String projectKey, EnvironmentType envType, Long version, String snapshotHash, long publishedTimestamp
    ) {}

    @Data
    public static class HeartbeatRequest {
        private String instanceId;
        private String projectKey;
        private EnvironmentType envType;
        private String ipAddress;
        private Long currentVersion;
        private List<String> declaredPolicyKeys;
        private List<String> fallbackPolicyKeys;
    }

    public record SecretResolveResponse(String refId, String secretValue) {}
}
