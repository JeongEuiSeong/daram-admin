package com.daram.admin.sdk.cache;

import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicReference;

@Component
@Slf4j
public class LocalSnapshotStore {

    private final AtomicReference<ConfigurationSnapshot> memoryCache = new AtomicReference<>();
    private final Path localDiskPath;
    private final ObjectMapper objectMapper;

    public LocalSnapshotStore(DaramSdkProperties properties, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        String cacheDir = properties.getLocalCacheDir();
        new File(cacheDir).mkdirs();
        this.localDiskPath = Paths.get(cacheDir, String.format("snapshot-%s-%s.json",
                properties.getProjectKey(), properties.getEnvType()));

        // 기동 시 로컬 디스크 캐시가 있으면 먼저 로드 (Fail-safe)
        loadFromDisk();
    }

    public ConfigurationSnapshot get() {
        return memoryCache.get();
    }

    public Long getCurrentVersion() {
        ConfigurationSnapshot snapshot = memoryCache.get();
        return snapshot != null ? snapshot.getVersion() : 0L;
    }

    public synchronized void update(ConfigurationSnapshot newSnapshot) {
        if (newSnapshot == null) {
            return;
        }
        memoryCache.set(newSnapshot);
        saveToDisk(newSnapshot);
        log.info("Local snapshot updated to version {} (ID: {})", newSnapshot.getVersion(), newSnapshot.getSnapshotId());
    }

    private void loadFromDisk() {
        try {
            if (Files.exists(localDiskPath)) {
                byte[] bytes = Files.readAllBytes(localDiskPath);
                ConfigurationSnapshot snapshot = objectMapper.readValue(bytes, ConfigurationSnapshot.class);
                memoryCache.set(snapshot);
                log.info("Loaded fallback snapshot from disk: version {}", snapshot.getVersion());
            }
        } catch (Exception e) {
            log.warn("Could not load snapshot from disk: {}", e.getMessage());
        }
    }

    private void saveToDisk(ConfigurationSnapshot snapshot) {
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(snapshot);
            Files.write(localDiskPath, bytes);
        } catch (Exception e) {
            log.warn("Failed to persist snapshot to disk: {}", e.getMessage());
        }
    }
}
