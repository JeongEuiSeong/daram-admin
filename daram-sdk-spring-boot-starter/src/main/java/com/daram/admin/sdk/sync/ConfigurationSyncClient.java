package com.daram.admin.sdk.sync;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.config.AuthRejectionLogger;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.policy.SystemPolicyClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.InetAddress;
import java.util.UUID;

@Component
@Slf4j
public class ConfigurationSyncClient {

    private final RestClient restClient;
    private final LocalSnapshotStore snapshotStore;
    private final DaramSdkProperties properties;
    private final SystemPolicyClient systemPolicyClient;
    private final String instanceId;
    private final AuthRejectionLogger authRejectionLogger = new AuthRejectionLogger(log);

    public ConfigurationSyncClient(LocalSnapshotStore snapshotStore, DaramSdkProperties properties) {
        this(snapshotStore, properties, new DaramRestClientFactory());
    }

    public ConfigurationSyncClient(LocalSnapshotStore snapshotStore, DaramSdkProperties properties,
                                   DaramRestClientFactory restClientFactory) {
        this(snapshotStore, properties, restClientFactory, null);
    }

    @Autowired
    public ConfigurationSyncClient(LocalSnapshotStore snapshotStore, DaramSdkProperties properties,
                                   DaramRestClientFactory restClientFactory,
                                   SystemPolicyClient systemPolicyClient) {
        this.systemPolicyClient = systemPolicyClient;
        this.snapshotStore = snapshotStore;
        this.properties = properties;
        this.instanceId = "inst-" + UUID.randomUUID().toString().substring(0, 8);
        this.restClient = restClientFactory.create(properties);
    }

    public String getInstanceId() {
        return instanceId;
    }

    /** 첫 스냅샷 동기화 리스너 순서. PolicyReconciler 기동 요약(최저 우선순위)보다 먼저 실행된다. */
    public static final int STARTUP_SYNC_ORDER = 0;

    @EventListener(ApplicationReadyEvent.class)
    @Order(STARTUP_SYNC_ORDER)
    public void onStartup() {
        log.info("Daram SDK initialized. Instance ID: {}", instanceId);
        syncSnapshot();
        sendHeartbeat();
    }

    @Scheduled(fixedDelayString = "${daram.sdk.sync-interval-ms:5000}")
    public void pollVersion() {
        try {
            record VersionDto(String projectKey, EnvironmentType envType, Long version, String snapshotHash) {}
            VersionDto versionInfo = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/v1/sync/version")
                            .queryParam("projectKey", properties.getProjectKey())
                            .queryParam("envType", properties.getEnvType())
                            .build())
                    .retrieve()
                    .body(VersionDto.class);

            if (versionInfo != null && versionInfo.version() > snapshotStore.getCurrentVersion()) {
                log.info("New snapshot detected (local v{} -> remote v{}). Downloading...",
                        snapshotStore.getCurrentVersion(), versionInfo.version());
                syncSnapshot();
            }
        } catch (Exception e) {
            authRejectionLogger.report("sync/version", e);
            log.debug("Polling failed (server might be down, using local cache): {}", e.getMessage());
        }
    }

    public synchronized void syncSnapshot() {
        try {
            ConfigurationSnapshot remoteSnapshot = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/v1/sync/snapshot")
                            .queryParam("projectKey", properties.getProjectKey())
                            .queryParam("envType", properties.getEnvType())
                            .build())
                    .retrieve()
                    .body(ConfigurationSnapshot.class);

            if (remoteSnapshot != null) {
                snapshotStore.update(remoteSnapshot);
            }
        } catch (Exception e) {
            authRejectionLogger.report("sync/snapshot", e);
            log.warn("Failed to sync snapshot from Management Plane: {}. Using existing cache.", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${daram.sdk.heartbeat-interval-ms:15000}")
    public void sendHeartbeat() {
        try {
            String ip = InetAddress.getLocalHost().getHostAddress();
            restClient.post()
                    .uri("/api/v1/sync/heartbeat")
                    .body(HeartbeatPayload.of(instanceId, properties.getProjectKey(), properties.getEnvType(), ip,
                            snapshotStore.getCurrentVersion(), systemPolicyClient))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            authRejectionLogger.report("sync/heartbeat", e);
            log.debug("Heartbeat failed: {}", e.getMessage());
        }
    }
}
