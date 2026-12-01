package com.example.receiver.batch;

import com.daram.admin.sdk.batch.DaramBatchContext;
import com.daram.admin.sdk.batch.DaramBatchJob;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 비즈니스 서비스에 구현된 실제 배치 잡 핸들러 샘플
 * - Strict DB-first 정책: 코드에는 오직 식별 키(key)만 선언하며,
 *   배치명, 설명, 실행 스케줄(Cron), 활성화(Kill-Switch)는 Control Plane DB에서 제어됩니다.
 */
@Component
@Slf4j
public class SampleBatchJobs {

    @DaramBatchJob(key = "daily-settlement")
    public void runDailySettlement(DaramBatchContext ctx) throws InterruptedException {
        String targetDate = ctx.getParam("targetDate", LocalDate.now().minusDays(1).toString());
        int itemCount = ctx.getIntParam("itemCount", 6);
        boolean simulateFail = ctx.getBooleanParam("simulateFail", false);

        log.info("[SampleBatch:daily-settlement] 정산 시작 - targetDate={}, itemCount={}, simulateFail={}",
                targetDate, itemCount, simulateFail);

        for (int i = 1; i <= itemCount; i++) {
            if (ctx.isStopRequested()) {
                log.warn("[SampleBatch:daily-settlement] 관리자 중단 신호 수신! {}/{} 건까지 안전 정산 후 중단합니다.",
                        i - 1, itemCount);
                ctx.markStopped();
                return;
            }

            Thread.sleep(400L);

            if (simulateFail && i == Math.min(3, itemCount)) {
                ctx.incrementFail();
                throw new IllegalStateException("가맹점 정산 원장 불일치 시뮬레이션 장애 (targetDate=" + targetDate + ")");
            }

            ctx.incrementSuccess();
            log.debug("[SampleBatch:daily-settlement] 가맹점 #{} 정산 완료 ({}/{})", i, i, itemCount);
        }

        log.info("[SampleBatch:daily-settlement] 정산 완료 - 총 {}건 성공", ctx.getSuccessCount().get());
    }

    @DaramBatchJob(key = "expired-order-cleanup")
    public void cleanupExpiredOrders(DaramBatchContext ctx) throws InterruptedException {
        int expireMinutes = ctx.getIntParam("expireMinutes", 30);
        log.info("[SampleBatch:expired-order-cleanup] {}분 이상 경과한 미결제 주문 정리 시작", expireMinutes);

        for (int i = 1; i <= 3; i++) {
            if (ctx.isStopRequested()) {
                ctx.markStopped();
                return;
            }
            Thread.sleep(200L);
            ctx.incrementSuccess();
        }

        log.info("[SampleBatch:expired-order-cleanup] 만료 주문 {}건 정리 완료", ctx.getSuccessCount().get());
    }
}
