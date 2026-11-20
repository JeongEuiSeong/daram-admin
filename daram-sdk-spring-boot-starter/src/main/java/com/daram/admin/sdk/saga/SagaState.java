package com.daram.admin.sdk.saga;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class SagaState {
    private String sagaId;
    private String sagaName;
    private SagaStatus status;
    private String currentStep;
    private List<String> completedSteps = new ArrayList<>();
    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;

    public SagaState() {
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
        this.status = SagaStatus.PENDING;
    }

    public SagaState(String sagaId, String sagaName) {
        this();
        this.sagaId = sagaId;
        this.sagaName = sagaName;
    }

    public String getSagaId() {
        return sagaId;
    }

    public void setSagaId(String sagaId) {
        this.sagaId = sagaId;
    }

    public String getSagaName() {
        return sagaName;
    }

    public void setSagaName(String sagaName) {
        this.sagaName = sagaName;
    }

    public SagaStatus getStatus() {
        return status;
    }

    public void setStatus(SagaStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public String getCurrentStep() {
        return currentStep;
    }

    public void setCurrentStep(String currentStep) {
        this.currentStep = currentStep;
        this.updatedAt = Instant.now();
    }

    public List<String> getCompletedSteps() {
        return completedSteps;
    }

    public void setCompletedSteps(List<String> completedSteps) {
        this.completedSteps = completedSteps;
    }

    public void addCompletedStep(String stepName) {
        if (this.completedSteps == null) {
            this.completedSteps = new ArrayList<>();
        }
        this.completedSteps.add(stepName);
        this.updatedAt = Instant.now();
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
        this.updatedAt = Instant.now();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
