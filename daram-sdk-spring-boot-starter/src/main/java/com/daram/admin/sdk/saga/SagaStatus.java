package com.daram.admin.sdk.saga;

public enum SagaStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    COMPENSATING,
    COMPENSATED,
    COMPENSATION_FAILED
}
