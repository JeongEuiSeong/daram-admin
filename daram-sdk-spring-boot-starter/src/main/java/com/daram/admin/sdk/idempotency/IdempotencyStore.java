package com.daram.admin.sdk.idempotency;

/**
 * 멱등성 저장소 인터페이스
 * - 기본 구현체: MemoryIdempotencyStore (로컬 메모리)
 * - 확장 구현체: RedisIdempotencyStore (운영 분산 환경)
 */
public interface IdempotencyStore {

    /**
     * 원자적 락 선점 시도
     * @return 성공 시 true (새로운 요청), 이미 존재하면 false
     */
    boolean tryAcquire(String key, long ttlSeconds);

    /**
     * 기존 기록 조회
     */
    IdempotencyRecord get(String key);

    /**
     * 처리 완료 후 응답 캐싱
     */
    void saveResponse(String key, Object response, long ttlSeconds);

    /**
     * 실패/예외 발생 시 락 해제
     */
    void release(String key);
}
