package com.daram.admin.sdk.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 인메모리 분산 멱등성 저장소 (기본 로컬 개발용)
 * - ConcurrentHashMap 기반의 원자적 선점 및 TTL 관리
 */
@RequiredArgsConstructor
@Slf4j
public class MemoryIdempotencyStore implements IdempotencyStore {

    private final ObjectMapper objectMapper;
    private final Map<String, IdempotencyRecord> store = new ConcurrentHashMap<>();

    @Override
    public boolean tryAcquire(String key, long ttlSeconds) {
        cleanIfExpired(key);

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);

        IdempotencyRecord initialRecord = IdempotencyRecord.builder()
                .key(key)
                .status(IdempotencyStatus.IN_PROGRESS)
                .createdAt(now)
                .expiresAt(expiresAt)
                .build();

        IdempotencyRecord existing = store.putIfAbsent(key, initialRecord);
        return existing == null;
    }

    @Override
    public IdempotencyRecord get(String key) {
        cleanIfExpired(key);
        return store.get(key);
    }

    @Override
    public void saveResponse(String key, Object response, long ttlSeconds) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);

        String json = null;
        String className = null;
        if (response != null) {
            try {
                if (response instanceof org.springframework.http.ResponseEntity<?> entity) {
                    int statusCode = entity.getStatusCode().value();
                    Object body = entity.getBody();
                    String bodyJson = body != null ? objectMapper.writeValueAsString(body) : null;
                    CachedResponsePayload payload = new CachedResponsePayload(true, statusCode, bodyJson);
                    json = objectMapper.writeValueAsString(payload);
                    className = org.springframework.http.ResponseEntity.class.getName();
                } else {
                    String bodyJson = objectMapper.writeValueAsString(response);
                    CachedResponsePayload payload = new CachedResponsePayload(false, 200, bodyJson);
                    json = objectMapper.writeValueAsString(payload);
                    className = response.getClass().getName();
                }
            } catch (Exception e) {
                log.warn("Failed to serialize idempotency response for key: {}", key, e);
            }
        }

        IdempotencyRecord record = IdempotencyRecord.builder()
                .key(key)
                .status(IdempotencyStatus.COMPLETED)
                .createdAt(now)
                .expiresAt(expiresAt)
                .cachedResponseJson(json)
                .responseTypeClassName(className)
                .build();

        store.put(key, record);
    }

    @Override
    public void release(String key) {
        store.remove(key);
    }

    private void cleanIfExpired(String key) {
        IdempotencyRecord record = store.get(key);
        if (record != null && record.isExpired()) {
            store.remove(key);
        }
    }

    /**
     * 1분마다 만료된 멱등키 메모리 자동 청소
     */
    @Scheduled(fixedDelay = 60000)
    public void evictExpiredKeys() {
        Instant now = Instant.now();
        store.entrySet().removeIf(entry -> entry.getValue().getExpiresAt() != null && now.isAfter(entry.getValue().getExpiresAt()));
    }
}
