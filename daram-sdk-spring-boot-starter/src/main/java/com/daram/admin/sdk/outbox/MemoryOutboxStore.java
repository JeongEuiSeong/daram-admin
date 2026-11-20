package com.daram.admin.sdk.outbox;

import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
public class MemoryOutboxStore implements DaramOutboxStore {

    private final Map<String, DaramOutboxEvent> store = new ConcurrentHashMap<>();

    @Override
    public void save(DaramOutboxEvent event) {
        if (event == null || event.getEventId() == null) return;
        store.put(event.getEventId(), event);
        log.debug("[Outbox Saved] EventId: {}, Type: {}", event.getEventId(), event.getEventType());
    }

    @Override
    public Optional<DaramOutboxEvent> findById(String eventId) {
        if (eventId == null) return Optional.empty();
        return Optional.ofNullable(store.get(eventId));
    }

    @Override
    public List<DaramOutboxEvent> findPendingEvents(int limit) {
        return store.values().stream()
                .filter(e -> e.getStatus() == DaramOutboxEvent.OutboxStatus.PENDING)
                .sorted(Comparator.comparing(DaramOutboxEvent::getCreatedAt))
                .limit(limit)
                .collect(Collectors.toList());
    }

    @Override
    public List<DaramOutboxEvent> findFailedEvents(int limit) {
        return store.values().stream()
                .filter(e -> e.getStatus() == DaramOutboxEvent.OutboxStatus.FAILED)
                .sorted(Comparator.comparing(DaramOutboxEvent::getCreatedAt).reversed())
                .limit(limit)
                .collect(Collectors.toList());
    }

    @Override
    public void markPublished(String eventId) {
        DaramOutboxEvent event = store.get(eventId);
        if (event != null) {
            event.setStatus(DaramOutboxEvent.OutboxStatus.PUBLISHED);
            event.setPublishedAt(Instant.now());
            log.debug("[Outbox Published] EventId: {}", eventId);
        }
    }

    @Override
    public void markFailed(String eventId, String errorMessage, int maxRetries) {
        DaramOutboxEvent event = store.get(eventId);
        if (event != null) {
            event.setRetryCount(event.getRetryCount() + 1);
            event.setLastErrorMessage(errorMessage);
            if (event.getRetryCount() >= maxRetries) {
                event.setStatus(DaramOutboxEvent.OutboxStatus.FAILED);
                log.error("[Outbox Permanently Failed] EventId: {} reached max retries ({})", eventId, maxRetries);
            } else {
                log.warn("[Outbox Retry Scheduled] EventId: {}, retryCount: {}/{}", eventId, event.getRetryCount(), maxRetries);
            }
        }
    }

    @Override
    public boolean retryFailedEvent(String eventId) {
        DaramOutboxEvent event = store.get(eventId);
        if (event != null && event.getStatus() == DaramOutboxEvent.OutboxStatus.FAILED) {
            event.setStatus(DaramOutboxEvent.OutboxStatus.PENDING);
            event.setRetryCount(0);
            event.setLastErrorMessage(null);
            log.info("[Outbox Retry Reset] EventId: {} reset to PENDING", eventId);
            return true;
        }
        return false;
    }

    @Override
    public int cleanupPublishedEvents(Instant before) {
        if (before == null) return 0;
        List<String> toRemove = store.values().stream()
                .filter(e -> e.getStatus() == DaramOutboxEvent.OutboxStatus.PUBLISHED)
                .filter(e -> e.getPublishedAt() != null && e.getPublishedAt().isBefore(before))
                .map(DaramOutboxEvent::getEventId)
                .toList();

        toRemove.forEach(store::remove);
        return toRemove.size();
    }

    public void clear() {
        store.clear();
    }
}
