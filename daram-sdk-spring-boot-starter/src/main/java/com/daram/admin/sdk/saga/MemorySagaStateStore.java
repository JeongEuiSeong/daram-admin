package com.daram.admin.sdk.saga;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class MemorySagaStateStore implements SagaStateStore {

    private final Map<String, SagaState> store = new ConcurrentHashMap<>();

    @Override
    public void save(SagaState state) {
        if (state == null || state.getSagaId() == null) {
            return;
        }
        store.put(state.getSagaId(), state);
    }

    @Override
    public Optional<SagaState> findById(String sagaId) {
        if (sagaId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(store.get(sagaId));
    }

    @Override
    public List<SagaState> findByStatus(SagaStatus status) {
        if (status == null) {
            return new ArrayList<>(store.values());
        }
        return store.values().stream()
                .filter(s -> s.getStatus() == status)
                .collect(Collectors.toList());
    }

    public void clear() {
        store.clear();
    }
}
