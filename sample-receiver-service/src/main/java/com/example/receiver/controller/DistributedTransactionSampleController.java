package com.example.receiver.controller;

import com.daram.admin.sdk.idempotency.Idempotent;
import com.daram.admin.sdk.outbox.DaramOutboxPublisher;
import com.daram.admin.sdk.saga.SagaCoordinator;
import com.daram.admin.sdk.saga.SagaResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/sample/orders")
public class DistributedTransactionSampleController {

    private static final Logger log = LoggerFactory.getLogger(DistributedTransactionSampleController.class);

    private final SagaCoordinator sagaCoordinator;
    private final DaramOutboxPublisher outboxPublisher;

    public DistributedTransactionSampleController(SagaCoordinator sagaCoordinator,
                                                 DaramOutboxPublisher outboxPublisher) {
        this.sagaCoordinator = sagaCoordinator;
        this.outboxPublisher = outboxPublisher;
    }

    public static class OrderRequest {
        private String orderId;
        private Long userId;
        private Long amount;
        private boolean simulateFailureAtPg;

        public String getOrderId() { return orderId; }
        public void setOrderId(String orderId) { this.orderId = orderId; }
        public Long getUserId() { return userId; }
        public void setUserId(Long userId) { this.userId = userId; }
        public Long getAmount() { return amount; }
        public void setAmount(Long amount) { this.amount = amount; }
        public boolean isSimulateFailureAtPg() { return simulateFailureAtPg; }
        public void setSimulateFailureAtPg(boolean simulateFailureAtPg) { this.simulateFailureAtPg = simulateFailureAtPg; }
    }

    public static class OrderSagaContext {
        public String orderId;
        public Long userId;
        public Long amount;
        public boolean stockReserved = false;
        public boolean pointsDeducted = false;
        public boolean pgApproved = false;
        public List<String> logs = new ArrayList<>();
    }

    /**
     * 분산 트랜잭션 & 멱등성 거버넌스 시연 API:
     * 1. @Idempotent: orderId 기준으로 동일 키 동시 요청 차단(409) 및 중복 요청 시 이전 성공 결과 캐시 반환
     * 2. SagaCoordinator: 단계별 실행(재고 선점 -> 포인트 차감 -> PG 승인) 및 장애 시 역순 보상(LIFO)
     * 3. DaramOutboxPublisher: 주문 완료 트랜잭셔널 아웃박스 이벤트 발행
     */
    @PostMapping("/checkout")
    @Idempotent(key = "#request.orderId", ttlSeconds = 300)
    public ResponseEntity<?> checkout(@RequestBody OrderRequest request) {
        log.info("[Order Checkout] 주문 요청 접수됨: orderId={}, amount={}, simulateFailure={}",
                request.getOrderId(), request.getAmount(), request.isSimulateFailureAtPg());

        OrderSagaContext context = new OrderSagaContext();
        context.orderId = request.getOrderId();
        context.userId = request.getUserId();
        context.amount = request.getAmount();

        // Saga 실행: 재고 선점 -> 포인트 차감 -> PG 결제 승인
        SagaResult<OrderSagaContext> sagaResult = sagaCoordinator.builder(context)
                .sagaId(request.getOrderId())
                .name("ORDER_CHECKOUT_SAGA")
                .step("RESERVE_STOCK")
                    .action(ctx -> {
                        ctx.stockReserved = true;
                        ctx.logs.add("재고 선점 완료 (Stock -1)");
                        log.info("[Saga Action] 재고 선점 성공: orderId={}", ctx.orderId);
                    })
                    .compensate(ctx -> {
                        ctx.stockReserved = false;
                        ctx.logs.add("보상: 재고 선점 복원 (Stock +1)");
                        log.warn("[Saga Compensate] 재고 복구 실행: orderId={}", ctx.orderId);
                    })
                .step("DEDUCT_POINTS")
                    .action(ctx -> {
                        ctx.pointsDeducted = true;
                        ctx.logs.add("포인트 차감 완료 (Points -" + ctx.amount + ")");
                        log.info("[Saga Action] 포인트 차감 성공: orderId={}", ctx.orderId);
                    })
                    .compensate(ctx -> {
                        ctx.pointsDeducted = false;
                        ctx.logs.add("보상: 포인트 환불 (Points +" + ctx.amount + ")");
                        log.warn("[Saga Compensate] 포인트 환불 실행: orderId={}", ctx.orderId);
                    })
                .step("PG_CHARGE")
                    .action(ctx -> {
                        if (request.isSimulateFailureAtPg()) {
                            ctx.logs.add("PG 승인 실패: PG사 네트워크 응답 타임아웃!");
                            throw new RuntimeException("PG사 결제 승인 네트워크 타임아웃 발생 (가상 장애)");
                        }
                        ctx.pgApproved = true;
                        ctx.logs.add("PG 카드 승인 완료 (" + ctx.amount + "원)");
                        log.info("[Saga Action] PG 결제 승인 성공: orderId={}", ctx.orderId);
                    })
                    .compensate(ctx -> {
                        ctx.pgApproved = false;
                        ctx.logs.add("보상: PG 승인 취소 API 호출");
                        log.warn("[Saga Compensate] PG 취소 실행: orderId={}", ctx.orderId);
                    })
                .execute();

        if (!sagaResult.isSuccess()) {
            return ResponseEntity.status(500).body(Map.of(
                    "success", false,
                    "orderId", request.getOrderId(),
                    "status", sagaResult.getStatus(),
                    "errorMessage", sagaResult.getError() != null ? sagaResult.getError().getMessage() : "Unknown",
                    "executedSteps", sagaResult.getExecutedSteps(),
                    "compensatedSteps", sagaResult.getCompensatedSteps(),
                    "logs", sagaResult.getContext().logs
            ));
        }

        // 트랜잭셔널 아웃박스 이벤트 발행 (비즈니스 처리 후 원자적 이벤트 등록 및 비동기 전송)
        outboxPublisher.publish(
                "order.completed",
                request.getOrderId(),
                Map.of(
                        "orderId", request.getOrderId(),
                        "userId", request.getUserId(),
                        "amount", request.getAmount(),
                        "completedAt", Instant.now().toString()
                )
        );

        return ResponseEntity.ok(Map.of(
                "success", true,
                "orderId", request.getOrderId(),
                "status", sagaResult.getStatus(),
                "executedSteps", sagaResult.getExecutedSteps(),
                "logs", sagaResult.getContext().logs,
                "message", "주문 및 결제가 성공적으로 완료되었습니다 (Outbox 이벤트 발행됨)"
        ));
    }
}
