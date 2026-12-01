package com.daram.admin.sdk.batch;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Daram 플랫폼 분산 배치 거버넌스 대상 메서드를 선언합니다.
 * - Strict DB-first 정책에 따라 코드에는 오직 식별 키(key)만 선언하며,
 *   배치명(name), 설명(description), 실행 스케줄(cron), 활성화 여부는 모두 Control Plane DB에서 관리합니다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface DaramBatchJob {

    /**
     * DB의 batch_jobs.job_key와 매칭되는 고유 식별자
     */
    String key() default "";

    /**
     * key()의 별칭
     */
    String value() default "";
}
