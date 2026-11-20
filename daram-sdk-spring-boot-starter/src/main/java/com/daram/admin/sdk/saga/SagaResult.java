package com.daram.admin.sdk.saga;

import java.util.ArrayList;
import java.util.List;

public class SagaResult<T> {
    private final String sagaId;
    private final String sagaName;
    private final boolean success;
    private final SagaStatus status;
    private final T context;
    private final Throwable error;
    private final List<String> executedSteps;
    private final List<String> compensatedSteps;
    private final List<Throwable> compensationErrors;

    public SagaResult(String sagaId, String sagaName, boolean success, SagaStatus status,
                      T context, Throwable error, List<String> executedSteps,
                      List<String> compensatedSteps, List<Throwable> compensationErrors) {
        this.sagaId = sagaId;
        this.sagaName = sagaName;
        this.success = success;
        this.status = status;
        this.context = context;
        this.error = error;
        this.executedSteps = executedSteps != null ? executedSteps : new ArrayList<>();
        this.compensatedSteps = compensatedSteps != null ? compensatedSteps : new ArrayList<>();
        this.compensationErrors = compensationErrors != null ? compensationErrors : new ArrayList<>();
    }

    public String getSagaId() {
        return sagaId;
    }

    public String getSagaName() {
        return sagaName;
    }

    public boolean isSuccess() {
        return success;
    }

    public SagaStatus getStatus() {
        return status;
    }

    public T getContext() {
        return context;
    }

    public Throwable getError() {
        return error;
    }

    public List<String> getExecutedSteps() {
        return executedSteps;
    }

    public List<String> getCompensatedSteps() {
        return compensatedSteps;
    }

    public List<Throwable> getCompensationErrors() {
        return compensationErrors;
    }
}
