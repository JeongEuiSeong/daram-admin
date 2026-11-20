package com.daram.admin.sdk.saga;

public class SagaException extends RuntimeException {
    private final SagaResult<?> result;

    public SagaException(String message, SagaResult<?> result) {
        super(message, result != null ? result.getError() : null);
        this.result = result;
    }

    public SagaResult<?> getResult() {
        return result;
    }
}
