package com.daram.admin.sdk.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotentAspectTest {

    private MemoryIdempotencyStore store;
    private ObjectMapper objectMapper;
    private SamplePaymentService proxyService;
    private SamplePaymentService targetService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        store = new MemoryIdempotencyStore(objectMapper);
        IdempotentAspect aspect = new IdempotentAspect(store, objectMapper);

        targetService = new SamplePaymentService();
        AspectJProxyFactory factory = new AspectJProxyFactory(targetService);
        factory.addAspect(aspect);
        proxyService = factory.getProxy();
    }

    @Test
    @DisplayName("멱등성 기본 동작 - 동일 멱등키 재호출 시 비즈니스 로직을 재실행하지 않고 캐시 응답 반환")
    void idempotencyCachedResponse() {
        PaymentRequest request = new PaymentRequest("PAY-1001", 50000, "USER-77");

        // 1. 최초 호출
        PaymentResult result1 = proxyService.charge(request);
        assertThat(result1.getStatus()).isEqualTo("SUCCESS");
        assertThat(result1.getApprovedAmount()).isEqualTo(50000);
        assertThat(targetService.getExecutionCount()).isEqualTo(1);

        // 2. 동일한 멱등키로 2번째 호출 -> targetService 실행 횟수는 여전히 1이어야 함!
        PaymentResult result2 = proxyService.charge(request);
        assertThat(result2.getStatus()).isEqualTo("SUCCESS");
        assertThat(result2.getApprovedAmount()).isEqualTo(50000);
        assertThat(result2.getTransactionId()).isEqualTo(result1.getTransactionId()); // 동일한 이전 거래번호 반환
        assertThat(targetService.getExecutionCount()).isEqualTo(1); // 비즈니스 로직 재실행 차단 검증!
    }

    @Test
    @DisplayName("동시성 경합 차단 - 선행 요청이 처리 중(IN_PROGRESS)일 때 동일 멱등키 동시 인입 시 409 Conflict 예외 발생")
    void concurrentCallConflict() throws Exception {
        CountDownLatch inProgressLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(1);

        PaymentRequest request = new PaymentRequest("PAY-CONCURRENT-99", 10000, "USER-99");

        ExecutorService executor = Executors.newFixedThreadPool(2);

        // 스레드 1: 시간이 걸리는 결제 처리 시작
        Future<?> future1 = executor.submit(() -> {
            proxyService.chargeWithDelay(request, inProgressLatch, finishLatch);
        });

        // 스레드 1이 처리 시작할 때까지 대기
        inProgressLatch.await(2, TimeUnit.SECONDS);

        // 스레드 2: 동일 멱등키로 동시 요청 시도 -> 409 Conflict 발생 검증!
        assertThatThrownBy(() -> proxyService.charge(request))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("이미 요청이 처리 중입니다");

        // 스레드 1 종료 해제
        finishLatch.countDown();
        future1.get(2, TimeUnit.SECONDS);

        executor.shutdown();
    }

    @Test
    @DisplayName("예외 발생 시 락 해제 (releaseOnFailure) - 실패 후 재시도 시 정상 처리")
    void releaseOnFailureAndRetrySuccess() {
        PaymentRequest request = new PaymentRequest("PAY-FAIL-RETRY", 20000, "USER-FAIL");

        // 1. 고의 예외 발생 -> 락이 해제되어야 함
        targetService.setShouldFail(true);
        assertThatThrownBy(() -> proxyService.charge(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("결제 게이트웨이 일시적 오류");

        // 2. 락이 해제되었으므로 다음 재시도는 정상 성공해야 함
        targetService.setShouldFail(false);
        PaymentResult retryResult = proxyService.charge(request);
        assertThat(retryResult.getStatus()).isEqualTo("SUCCESS");
        assertThat(retryResult.getApprovedAmount()).isEqualTo(20000);
    }

    // --- 테스트용 결제 서비스 및 DTO ---

    public static class SamplePaymentService {
        private final AtomicInteger executionCount = new AtomicInteger(0);
        private volatile boolean shouldFail = false;

        @Idempotent(key = "#request.paymentId", ttlSeconds = 60)
        public PaymentResult charge(PaymentRequest request) {
            executionCount.incrementAndGet();
            if (shouldFail) {
                throw new IllegalStateException("결제 게이트웨이 일시적 오류");
            }
            return new PaymentResult("TX-" + UUID.randomUUID().toString().substring(0, 8), "SUCCESS", request.getAmount());
        }

        @Idempotent(key = "#request.paymentId", ttlSeconds = 60)
        public PaymentResult chargeWithDelay(PaymentRequest request, CountDownLatch started, CountDownLatch finish) {
            executionCount.incrementAndGet();
            started.countDown();
            try {
                finish.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
            return new PaymentResult("TX-SLOW-1", "SUCCESS", request.getAmount());
        }

        public int getExecutionCount() {
            return executionCount.get();
        }

        public void setShouldFail(boolean fail) {
            this.shouldFail = fail;
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentRequest {
        private String paymentId;
        private int amount;
        private String customerId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentResult {
        private String transactionId;
        private String status;
        private int approvedAmount;
    }
}
