package com.daram.admin.management.service;

import com.daram.admin.common.enums.DraftStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.util.HashUtil;
import com.daram.admin.management.domain.ConfigurationDraftEntity;
import com.daram.admin.management.domain.ConfigurationSnapshotEntity;
import com.daram.admin.management.domain.OutboxEventEntity;
import com.daram.admin.management.repository.ConfigurationDraftRepository;
import com.daram.admin.management.repository.ConfigurationSnapshotRepository;
import com.daram.admin.management.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PublishService {

    private final ConfigurationDraftRepository draftRepository;
    private final ConfigurationSnapshotRepository snapshotRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public ConfigurationSnapshotEntity publish(String projectKey, EnvironmentType envType, String operator) {
        ConfigurationDraftEntity draft = draftRepository.findByProjectKeyAndEnvType(projectKey, envType)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found for " + projectKey + " / " + envType));

        // 검증 및 승인 조건 체크
        if (envType == EnvironmentType.PROD) {
            if (draft.getStatus() != DraftStatus.APPROVED) {
                throw new IllegalStateException("PROD environment requires APPROVED status to publish. Current: " + draft.getStatus());
            }
        } else {
            if (draft.getStatus() != DraftStatus.VALIDATED && draft.getStatus() != DraftStatus.APPROVED) {
                throw new IllegalStateException("DEV/QA requires VALIDATED or APPROVED status to publish. Current: " + draft.getStatus());
            }
        }

        // 이전 최신 버전 조회 후 +1
        Optional<ConfigurationSnapshotEntity> latestSnapshot = snapshotRepository
                .findTopByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType);
        long newVersion = latestSnapshot.map(s -> s.getVersion() + 1).orElse(1L);

        String snapshotId = "snp-" + UUID.randomUUID().toString().substring(0, 12);
        String contentJson = draft.getContentJson();
        String snapshotHash = HashUtil.sha256(contentJson);

        // Snapshot 생성 및 저장 (불변 스냅샷)
        ConfigurationSnapshotEntity snapshot = ConfigurationSnapshotEntity.builder()
                .snapshotId(snapshotId)
                .projectKey(projectKey)
                .envType(envType)
                .version(newVersion)
                .contentJson(contentJson)
                .snapshotHash(snapshotHash)
                .publishedBy(operator)
                .publishedAt(Instant.now())
                .build();
        ConfigurationSnapshotEntity savedSnapshot = snapshotRepository.save(snapshot);

        // Transactional Outbox 이벤트 기록
        OutboxEventEntity outboxEvent = OutboxEventEntity.builder()
                .eventType("SNAPSHOT_PUBLISHED")
                .aggregateType("ConfigurationSnapshot")
                .aggregateId(savedSnapshot.getSnapshotId())
                .payloadJson(String.format("{\"projectKey\":\"%s\",\"envType\":\"%s\",\"version\":%d,\"snapshotId\":\"%s\"}",
                        projectKey, envType, newVersion, snapshotId))
                .processed(false)
                .build();
        outboxEventRepository.save(outboxEvent);

        // Draft 상태 업데이트
        draft.setStatus(DraftStatus.PUBLISHED);
        draft.setUpdatedAt(Instant.now());
        draftRepository.save(draft);

        return savedSnapshot;
    }

    /**
     * PRD 5.3: 과거 Snapshot을 현재 버전으로 재배포하는 신규 Publish로 처리
     */
    @Transactional
    public ConfigurationSnapshotEntity rollback(String projectKey, EnvironmentType envType, Long targetVersion, String operator) {
        ConfigurationSnapshotEntity targetSnapshot = snapshotRepository
                .findByProjectKeyAndEnvTypeAndVersion(projectKey, envType, targetVersion)
                .orElseThrow(() -> new IllegalArgumentException("Target version " + targetVersion + " snapshot not found"));

        Optional<ConfigurationSnapshotEntity> latestSnapshot = snapshotRepository
                .findTopByProjectKeyAndEnvTypeOrderByVersionDesc(projectKey, envType);
        long newVersion = latestSnapshot.map(s -> s.getVersion() + 1).orElse(1L);

        String snapshotId = "snp-" + UUID.randomUUID().toString().substring(0, 12);
        String contentJson = targetSnapshot.getContentJson();
        String snapshotHash = HashUtil.sha256(contentJson);

        ConfigurationSnapshotEntity rolledBackSnapshot = ConfigurationSnapshotEntity.builder()
                .snapshotId(snapshotId)
                .projectKey(projectKey)
                .envType(envType)
                .version(newVersion)
                .contentJson(contentJson)
                .snapshotHash(snapshotHash)
                .publishedBy(operator + " (Rollback to v" + targetVersion + ")")
                .publishedAt(Instant.now())
                .build();
        ConfigurationSnapshotEntity saved = snapshotRepository.save(rolledBackSnapshot);

        // Outbox 이벤트 기록
        OutboxEventEntity outboxEvent = OutboxEventEntity.builder()
                .eventType("SNAPSHOT_ROLLED_BACK")
                .aggregateType("ConfigurationSnapshot")
                .aggregateId(saved.getSnapshotId())
                .payloadJson(String.format("{\"projectKey\":\"%s\",\"envType\":\"%s\",\"version\":%d,\"targetVersion\":%d}",
                        projectKey, envType, newVersion, targetVersion))
                .processed(false)
                .build();
        outboxEventRepository.save(outboxEvent);

        return saved;
    }
}
