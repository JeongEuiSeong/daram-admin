package com.daram.admin.sdk.config;

import org.slf4j.Logger;
import org.springframework.web.client.RestClientResponseException;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 관리 서버가 SDK 클라이언트 키를 거부(401/403)했을 때 ERROR 로그를 남긴다.
 * 폴링 주기마다 로그가 쏟아지지 않도록 클라이언트 인스턴스당 1분에 최대 1회만 출력한다.
 * 키 값은 절대 로그에 포함하지 않는다. 예외는 삼키지 않으므로 호출부의 기존 폴백 동작은 그대로 유지된다.
 */
public class AuthRejectionLogger {

    static final long INTERVAL_NANOS = 60_000_000_000L;

    private final Logger log;
    private final AtomicLong lastLoggedNanos = new AtomicLong();
    private final AtomicLong pendingDropped = new AtomicLong();
    private volatile boolean everLogged = false;

    public AuthRejectionLogger(Logger log) {
        this.log = log;
    }

    /** @return 401/403 거부였으면 true (로그 억제 여부와 무관) */
    public boolean report(String call, Throwable e) {
        return report(call, e, 0);
    }

    /**
     * 401/403 거부를 보고하며, 폐기된 레코드 수를 누적했다가 다음 로그 출력 시 마지막 출력 이후의 누적 건수를 함께 남긴다.
     *
     * @return 401/403 거부였으면 true (로그 억제 여부와 무관)
     */
    public boolean report(String call, Throwable e, int droppedCount) {
        if (!(e instanceof RestClientResponseException re)) {
            return false;
        }
        int status = re.getStatusCode().value();
        if (status != 401 && status != 403) {
            return false;
        }
        if (droppedCount > 0) {
            pendingDropped.addAndGet(droppedCount);
        }
        long now = System.nanoTime();
        long last = lastLoggedNanos.get();
        if ((!everLogged || now - last >= INTERVAL_NANOS) && lastLoggedNanos.compareAndSet(last, now)) {
            everLogged = true;
            long dropped = pendingDropped.getAndSet(0);
            if (dropped > 0) {
                log.error("Management server rejected SDK request (call={}, status={}, droppedSinceLastLog={}). "
                        + "daram.sdk.client-key 설정을 확인하세요.", call, status, dropped);
            } else {
                log.error("Management server rejected SDK request (call={}, status={}). "
                        + "daram.sdk.client-key 설정을 확인하세요.", call, status);
            }
        }
        return true;
    }
}
