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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@Component
@Slf4j
public class LocalSnapshotStore {

    private final AtomicReference<ConfigurationSnapshot> memoryCache = new AtomicReference<>();
    private final Path localDiskPath;
    private final ObjectMapper objectMapper;
    private final List<Consumer<ConfigurationSnapshot>> updateListeners = new CopyOnWriteArrayList<>();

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
        for (Consumer<ConfigurationSnapshot> listener : updateListeners) {
            try {
                listener.accept(newSnapshot);
            } catch (Exception e) {
                // 값 노출 방지를 위해 예외 타입만 기록
                log.warn("Snapshot update listener failed: {}", e.getClass().getSimpleName());
            }
        }
    }

    /** 스냅샷 저장 직후 등록 순서대로 호출되는 리스너를 등록한다. 리스너 예외는 격리된다. */
    public void addUpdateListener(Consumer<ConfigurationSnapshot> listener) {
        updateListeners.add(listener);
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
