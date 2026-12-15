package com.daram.admin.sdk.config;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

/**
 * 관리 서버 호출 실패가 "잠시 뒤 다시 보내면 성공할 수 있는" 실패인지 판정한다.
 * 연결 실패·시간 초과(서버 재시작·배포 중), 5xx, 408, 429 는 재전송 대상이다.
 * 그 밖의 4xx(요청 자체가 잘못됨, 인증 거부 등)는 다시 보내도 같으므로 재전송하지 않는다.
 */
public final class TransientFailures {

    private TransientFailures() {
    }

    public static boolean isTransient(Throwable e) {
        if (e instanceof ResourceAccessException) {
            return true;
        }
        if (e instanceof RestClientResponseException re) {
            int status = re.getStatusCode().value();
            return status >= 500 || status == 408 || status == 429;
        }
        return false;
    }
}
