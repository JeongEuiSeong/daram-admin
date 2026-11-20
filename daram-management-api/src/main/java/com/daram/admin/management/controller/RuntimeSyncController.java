package com.daram.admin.management.controller;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.RuntimeInstanceEntity;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.RuntimeInstanceRepository;
import com.daram.admin.management.secret.DbEnvelopeSecretProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/sync")
@RequiredArgsConstructor
@Slf4j
public class RuntimeSyncController {

    private final ConfigurationSnapshotRepository snapshotRepository;
    private final RuntimeInstanceRepository instanceRepository;
    private final DbEnvelopeSecretProvider secretProvider;
    private final ObjectMapper objectMapper;

    /**
     * SDK가 기동 또는 업데이트 시 최신 불변 스냅샷을 조회
     */
    @GetMapping("/snapshot")
    public ResponseEntity<ConfigurationSnapshot> getLatestSnapshot(
            @RequestParam("projectKey") String projectKey,
            @RequestParam("envType") EnvironmentType envType) {
        Optional<ConfigurationSnapshotEntity> entityOpt =
                snapshotRepository.findTopByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType);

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
            @RequestParam("projectKey") String projectKey,
            @RequestParam("envType") EnvironmentType envType) {
        Optional<ConfigurationSnapshotEntity> entityOpt =
                snapshotRepository.findTopByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType);

        return entityOpt
                .map(entity -> ResponseEntity.ok(new SyncVersionResponse(
                        entity.getProjectKey(),
                        entity.getEnvType(),
                        entity.getVersion(),
                        entity.getSnapshotHash(),
                        entity.getPublishedAt().toEpochMilli())))
                .orElseGet(() -> ResponseEntity.ok(new SyncVersionResponse(projectKey, envType, 0L, null, 0L)));
    }

    /**
     * SDK 인스턴스 하트비트 및 적용 버전 보고
     */
    @PostMapping("/heartbeat")
    public ResponseEntity<Void> heartbeat(@RequestBody HeartbeatRequest request) {
        Optional<RuntimeInstanceEntity> existingOpt = instanceRepository.findByInstanceId(request.getInstanceId());
        RuntimeInstanceEntity instance = existingOpt.orElseGet(() -> RuntimeInstanceEntity.builder()
                .instanceId(request.getInstanceId())
                .projectKey(request.getProjectKey())
                .envType(request.getEnvType())
                .build());

        instance.setIpAddress(request.getIpAddress());
        instance.setCurrentSnapshotVersion(request.getCurrentVersion());
        instance.setStatus("ACTIVE");
        instance.setLastHeartbeatAt(Instant.now());
        instanceRepository.save(instance);

        return ResponseEntity.ok().build();
    }

    /**
     * SDK 전용 시크릿 복호화 조회
     */
    @GetMapping("/secret/{refId}")
    public ResponseEntity<SecretResolveResponse> resolveSecret(@PathVariable("refId") String refId) {
        try {
            String plainValue = secretProvider.resolveSecret(refId);
            return ResponseEntity.ok(new SecretResolveResponse(refId, plainValue));
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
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
    }

    public record SecretResolveResponse(String refId, String secretValue) {}
}
