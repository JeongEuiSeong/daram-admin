package com.daram.admin.sdk.saga;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class SagaStep<T> {
    private final String name;
    private final Consumer<T> action;
    private final BiConsumer<T, Throwable> compensation;

    public SagaStep(String name, Consumer<T> action, BiConsumer<T, Throwable> compensation) {
        this.name = name;
        this.action = action;
        this.compensation = compensation;
    }

    public String getName() {
        return name;
    }

    public Consumer<T> getAction() {
        return action;
    }

    public BiConsumer<T, Throwable> getCompensation() {
        return compensation;
    }
}
