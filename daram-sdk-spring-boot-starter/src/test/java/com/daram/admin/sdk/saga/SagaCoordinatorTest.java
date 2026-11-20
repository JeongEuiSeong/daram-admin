package com.daram.admin.sdk.saga;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaCoordinatorTest {

    private SagaStateStore stateStore;
    private SagaCoordinator coordinator;

    static class OrderContext {
        String orderId;
        int points = 1000;
        boolean paymentApproved = false;
        boolean inventoryReserved = false;
        List<String> executionLog = new ArrayList<>();
    }

    @BeforeEach
    void setUp() {
        stateStore = new MemorySagaStateStore();
        coordinator = new SagaCoordinator(stateStore);
    }

    @Test
    @DisplayName("정상 시나리오: 모든 단계가 성공하고 상태가 COMPLETED로 완료된다")
    void shouldCompleteAllStepsSuccessfully() {
        OrderContext context = new OrderContext();
        context.orderId = "ORD-001";

        SagaResult<OrderContext> result = coordinator.builder(context)
                .sagaId("saga-ord-001")
                .name("ORDER_CHECKOUT")
                .step("RESERVE_INVENTORY")
                    .action(ctx -> {
                        ctx.inventoryReserved = true;
                        ctx.executionLog.add("INVENTORY_RESERVED");
                    })
                    .compensate(ctx -> {
                        ctx.inventoryReserved = false;
                        ctx.executionLog.add("INVENTORY_RELEASED");
                    })
                .step("DEDUCT_POINTS")
                    .action(ctx -> {
                        ctx.points -= 500;
                        ctx.executionLog.add("POINTS_DEDUCTED_500");
                    })
                    .compensate(ctx -> {
                        ctx.points += 500;
                        ctx.executionLog.add("POINTS_REFUNDED_500");
                    })
                .step("APPROVE_PAYMENT")
                    .action(ctx -> {
                        ctx.paymentApproved = true;
                        ctx.executionLog.add("PAYMENT_APPROVED");
                    })
                    .compensate(ctx -> {
                        ctx.paymentApproved = false;
                        ctx.executionLog.add("PAYMENT_CANCELLED");
                    })
                .execute();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getStatus()).isEqualTo(SagaStatus.COMPLETED);
        assertThat(result.getContext().inventoryReserved).isTrue();
        assertThat(result.getContext().points).isEqualTo(500);
        assertThat(result.getContext().paymentApproved).isTrue();
        assertThat(result.getContext().executionLog).containsExactly(
                "INVENTORY_RESERVED", "POINTS_DEDUCTED_500", "PAYMENT_APPROVED"
        );
        assertThat(result.getExecutedSteps()).containsExactly(
                "RESERVE_INVENTORY", "DEDUCT_POINTS", "APPROVE_PAYMENT"
        );
        assertThat(result.getCompensatedSteps()).isEmpty();

        // 저장소 상태 확인
        SagaState state = stateStore.findById("saga-ord-001").orElseThrow();
        assertThat(state.getStatus()).isEqualTo(SagaStatus.COMPLETED);
        assertThat(state.getCompletedSteps()).containsExactly(
                "RESERVE_INVENTORY", "DEDUCT_POINTS", "APPROVE_PAYMENT"
        );
    }

    @Test
    @DisplayName("실패 시나리오: 3번째 단계 실패 시 완료된 1, 2단계가 역순(LIFO)으로 보상 처리된다")
    void shouldCompensateInReverseOrderOnFailure() {
        OrderContext context = new OrderContext();
        context.orderId = "ORD-002";

        SagaResult<OrderContext> result = coordinator.builder(context)
                .sagaId("saga-ord-002")
                .name("ORDER_CHECKOUT_FAIL")
                .step("RESERVE_INVENTORY")
                    .action(ctx -> {
                        ctx.inventoryReserved = true;
                        ctx.executionLog.add("ACTION_INVENTORY");
                    })
                    .compensate(ctx -> {
                        ctx.inventoryReserved = false;
                        ctx.executionLog.add("COMPENSATE_INVENTORY");
                    })
                .step("DEDUCT_POINTS")
                    .action(ctx -> {
                        ctx.points -= 300;
                        ctx.executionLog.add("ACTION_POINTS");
                    })
                    .compensate(ctx -> {
                        ctx.points += 300;
                        ctx.executionLog.add("COMPENSATE_POINTS");
                    })
                .step("CALL_EXTERNAL_GATEWAY")
                    .action(ctx -> {
                        ctx.executionLog.add("ACTION_GATEWAY_FAIL");
                        throw new IllegalStateException("PG 결제 승인 통신 타임아웃!");
                    })
                    .compensate(ctx -> {
                        ctx.executionLog.add("COMPENSATE_GATEWAY");
                    })
                .execute();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getStatus()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(result.getError()).isInstanceOf(IllegalStateException.class);
        assertThat(result.getContext().points).isEqualTo(1000); // 롤백됨
        assertThat(result.getContext().inventoryReserved).isFalse(); // 롤백됨

        // 실행 및 보상 로그 확인: ACTION_INVENTORY -> ACTION_POINTS -> ACTION_GATEWAY_FAIL -> COMPENSATE_POINTS -> COMPENSATE_INVENTORY
        assertThat(result.getContext().executionLog).containsExactly(
                "ACTION_INVENTORY",
                "ACTION_POINTS",
                "ACTION_GATEWAY_FAIL",
                "COMPENSATE_POINTS",
                "COMPENSATE_INVENTORY"
        );

        assertThat(result.getExecutedSteps()).containsExactly("RESERVE_INVENTORY", "DEDUCT_POINTS");
        assertThat(result.getCompensatedSteps()).containsExactly("DEDUCT_POINTS", "RESERVE_INVENTORY");

        // 저장소 상태 확인
        SagaState state = stateStore.findById("saga-ord-002").orElseThrow();
        assertThat(state.getStatus()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(state.getFailureReason()).contains("PG 결제 승인 통신 타임아웃!");
    }

    @Test
    @DisplayName("보상 실패 시나리오: 보상 로직 실행 중 예외가 발생하면 COMPENSATION_FAILED 상태가 된다")
    void shouldMarkCompensationFailedWhenCompensateThrows() {
        OrderContext context = new OrderContext();
        context.orderId = "ORD-003";

        SagaResult<OrderContext> result = coordinator.builder(context)
                .sagaId("saga-ord-003")
                .step("STEP1")
                    .action(ctx -> ctx.executionLog.add("ACTION_1"))
                    .compensate(ctx -> {
                        throw new RuntimeException("보상 시스템 연동 실패!");
                    })
                .step("STEP2")
                    .action(ctx -> {
                        throw new RuntimeException("STEP2 오류");
                    })
                    .compensate(ctx -> ctx.executionLog.add("COMP_2"))
                .execute();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getStatus()).isEqualTo(SagaStatus.COMPENSATION_FAILED);
        assertThat(result.getCompensationErrors()).hasSize(1);
        assertThat(result.getCompensationErrors().get(0).getMessage()).isEqualTo("보상 시스템 연동 실패!");

        SagaState state = stateStore.findById("saga-ord-003").orElseThrow();
        assertThat(state.getStatus()).isEqualTo(SagaStatus.COMPENSATION_FAILED);
    }

    @Test
    @DisplayName("executeOrThrow: 실패 시 SagaException이 던져진다")
    void shouldThrowSagaExceptionWhenExecuteOrThrowFails() {
        OrderContext context = new OrderContext();

        assertThatThrownBy(() ->
                coordinator.builder(context)
                        .step("FAILING_STEP")
                        .action(ctx -> {
                            throw new IllegalArgumentException("입력 검증 오류");
                        })
                        .executeOrThrow()
        ).isInstanceOf(SagaException.class)
                .hasMessageContaining("Saga execution failed");
    }
}
