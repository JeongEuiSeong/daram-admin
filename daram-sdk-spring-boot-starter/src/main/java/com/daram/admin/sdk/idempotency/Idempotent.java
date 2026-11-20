package com.daram.admin.sdk.idempotency;

import java.lang.annotation.*;

/**
 * 분산 멱등성 가드 애노테이션
 * - SpEL 표현식 또는 HTTP 헤더를 기반으로 멱등키를 추출합니다.
 * - 동시 인입 시 락(Lock)을 통해 중복 실행을 원천 차단(409 Conflict)합니다.
 * - 첫 번째 요청이 완료되면 그 응답을 캐싱하여, 동일 멱등키 재요청 시 비즈니스 로직 재실행 없이 이전 결과를 즉시 반환합니다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    /**
     * 멱등키를 추출하기 위한 SpEL 표현식 (예: "#request.orderId", "#paymentId")
     */
    String key() default "";

    /**
     * HTTP 요청 헤더에서 멱등키를 추출할 때 사용할 헤더 이름 (예: "X-Idempotency-Key")
     * - key()와 headerName이 둘 다 지정되면 key()가 우선순위를 가집니다.
     */
    String headerName() default "X-Idempotency-Key";

    /**
     * 멱등성 유지 유효 시간 (초 단위, 기본 120초)
     */
    long ttlSeconds() default 120;

    /**
     * 비즈니스 로직 실행 중 예외 발생 시 멱등키를 즉시 해제하여 재시도를 허용할지 여부
     */
    boolean releaseOnFailure() default true;

    /**
     * 선행 요청이 아직 처리 중(IN_PROGRESS)일 때 후속 동시 요청에 반환할 에러 메시지
     */
    String messageOnConflict() default "동일한 멱등키로 이미 요청이 처리 중입니다. 잠시 후 다시 시도해주세요.";
}
