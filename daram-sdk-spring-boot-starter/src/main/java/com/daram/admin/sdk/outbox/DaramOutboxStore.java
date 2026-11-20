package com.daram.admin.sdk.outbox;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DaramOutboxStore {
    void save(DaramOutboxEvent event);
    Optional<DaramOutboxEvent> findById(String eventId);
    List<DaramOutboxEvent> findPendingEvents(int limit);
    List<DaramOutboxEvent> findFailedEvents(int limit);
    void markPublished(String eventId);
    void markFailed(String eventId, String errorMessage, int maxRetries);
    boolean retryFailedEvent(String eventId);
    int cleanupPublishedEvents(Instant before);
}
