package com.daram.admin.sdk.saga;

import java.util.List;
import java.util.Optional;

public interface SagaStateStore {
    void save(SagaState state);
    Optional<SagaState> findById(String sagaId);
    List<SagaState> findByStatus(SagaStatus status);
}
