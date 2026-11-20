package com.daram.admin.sdk.saga;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class SagaCoordinator {
    private static final Logger log = LoggerFactory.getLogger(SagaCoordinator.class);

    private final SagaStateStore stateStore;

    public SagaCoordinator(SagaStateStore stateStore) {
        this.stateStore = stateStore != null ? stateStore : new MemorySagaStateStore();
    }

    public <T> SagaBuilder<T> builder(T context) {
        return new SagaBuilder<>(this, context);
    }

    public <T> SagaResult<T> execute(String sagaId, String sagaName, T context, List<SagaStep<T>> steps) {
        String id = (sagaId != null && !sagaId.isBlank()) ? sagaId : UUID.randomUUID().toString();
        String name = (sagaName != null && !sagaName.isBlank()) ? sagaName : "UnnamedSaga";

        SagaState state = new SagaState(id, name);
        state.setStatus(SagaStatus.RUNNING);
        stateStore.save(state);

        List<SagaStep<T>> executedSteps = new ArrayList<>();
        List<String> executedStepNames = new ArrayList<>();
        List<String> compensatedStepNames = new ArrayList<>();
        List<Throwable> compensationErrors = new ArrayList<>();

        log.info("[Saga] Starting saga id={}, name={}, totalSteps={}", id, name, steps.size());

        for (SagaStep<T> step : steps) {
            String stepName = step.getName();
            try {
                log.info("[Saga] Executing step [{}] for saga id={}", stepName, id);
                state.setCurrentStep(stepName);
                stateStore.save(state);

                if (step.getAction() != null) {
                    step.getAction().accept(context);
                }

                executedSteps.add(step);
                executedStepNames.add(stepName);
                state.addCompletedStep(stepName);
                stateStore.save(state);
            } catch (Throwable ex) {
                log.warn("[Saga] Step [{}] failed for saga id={}. Triggering compensation. Error: {}",
                        stepName, id, ex.getMessage());

                state.setStatus(SagaStatus.COMPENSATING);
                state.setFailureReason("Failed at step [" + stepName + "]: " + ex.getMessage());
                stateStore.save(state);

                // Compensate in reverse order (LIFO)
                List<SagaStep<T>> reverseList = new ArrayList<>(executedSteps);
                Collections.reverse(reverseList);

                for (SagaStep<T> compStep : reverseList) {
                    String compName = compStep.getName();
                    if (compStep.getCompensation() != null) {
                        try {
                            log.info("[Saga] Compensating step [{}] for saga id={}", compName, id);
                            compStep.getCompensation().accept(context, ex);
                            compensatedStepNames.add(compName);
                        } catch (Throwable compEx) {
                            log.error("[Saga] Compensation error at step [{}] for saga id={}", compName, id, compEx);
                            compensationErrors.add(compEx);
                        }
                    }
                }

                if (compensationErrors.isEmpty()) {
                    state.setStatus(SagaStatus.COMPENSATED);
                    log.info("[Saga] Compensation completed successfully for saga id={}", id);
                } else {
                    state.setStatus(SagaStatus.COMPENSATION_FAILED);
                    log.error("[Saga] Compensation failed with {} errors for saga id={}",
                            compensationErrors.size(), id);
                }
                stateStore.save(state);

                return new SagaResult<>(id, name, false, state.getStatus(), context, ex,
                        executedStepNames, compensatedStepNames, compensationErrors);
            }
        }

        state.setStatus(SagaStatus.COMPLETED);
        state.setCurrentStep(null);
        stateStore.save(state);
        log.info("[Saga] Successfully completed saga id={}, name={}", id, name);

        return new SagaResult<>(id, name, true, SagaStatus.COMPLETED, context, null,
                executedStepNames, compensatedStepNames, compensationErrors);
    }

    public static class SagaBuilder<T> {
        private final SagaCoordinator coordinator;
        private final T context;
        private String sagaId;
        private String sagaName;
        private final List<SagaStep<T>> steps = new ArrayList<>();

        public SagaBuilder(SagaCoordinator coordinator, T context) {
            this.coordinator = coordinator;
            this.context = context;
        }

        public SagaBuilder<T> sagaId(String sagaId) {
            this.sagaId = sagaId;
            return this;
        }

        public SagaBuilder<T> name(String name) {
            this.sagaName = name;
            return this;
        }

        public StepBuilder<T> step(String stepName) {
            return new StepBuilder<>(this, stepName);
        }

        SagaBuilder<T> addStep(SagaStep<T> step) {
            this.steps.add(step);
            return this;
        }

        public SagaResult<T> execute() {
            return coordinator.execute(sagaId, sagaName, context, steps);
        }

        public T executeOrThrow() {
            SagaResult<T> result = execute();
            if (!result.isSuccess()) {
                throw new SagaException("Saga execution failed: " + result.getStatus(), result);
            }
            return result.getContext();
        }
    }

    public static class StepBuilder<T> {
        private final SagaBuilder<T> parent;
        private final String stepName;
        private Consumer<T> action;
        private BiConsumer<T, Throwable> compensation;

        public StepBuilder(SagaBuilder<T> parent, String stepName) {
            this.parent = parent;
            this.stepName = stepName;
        }

        public StepBuilder<T> action(Consumer<T> action) {
            this.action = action;
            return this;
        }

        public StepBuilder<T> compensate(Consumer<T> compensation) {
            this.compensation = (ctx, ex) -> compensation.accept(ctx);
            return this;
        }

        public StepBuilder<T> compensate(BiConsumer<T, Throwable> compensation) {
            this.compensation = compensation;
            return this;
        }

        public StepBuilder<T> step(String nextStepName) {
            parent.addStep(new SagaStep<>(stepName, action, compensation));
            return parent.step(nextStepName);
        }

        public SagaResult<T> execute() {
            parent.addStep(new SagaStep<>(stepName, action, compensation));
            return parent.execute();
        }

        public T executeOrThrow() {
            parent.addStep(new SagaStep<>(stepName, action, compensation));
            return parent.executeOrThrow();
        }
    }
}
