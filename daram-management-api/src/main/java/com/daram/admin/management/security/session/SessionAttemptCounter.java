package com.daram.admin.management.security.session;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 세션 단위 시도 횟수({@code session_attempt_counter}). pod 여러 대가 같은 세션을 공유하므로 횟수를 세션 속성이나
 * pod 메모리가 아니라 DB 에 두고, 모든 상태 전이를 조건부 UPDATE 한 문장 + 영향 행 수로 원자적으로 판단한다.
 * 병렬 요청이 어느 pod 로 가든 같은 행의 행 잠금에서 줄을 서므로 한도를 넘는 예약은 생기지 않는다.
 *
 * <p>모든 메서드는 {@code REQUIRES_NEW}: 요청 트랜잭션이 롤백되어도(예: 삭제 실패) 예약·실패 기록은 남는다.
 * FK 가 없어 세션 저장소가 꺼진 테스트의 세션 ID 에도 쓸 수 있고, 고아 행은 {@link SessionAttemptCounterCleanup} 이 지운다.
 */
@Component
public class SessionAttemptCounter {

    private final JdbcTemplate jdbc;

    public SessionAttemptCounter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 잠기지 않았고 {@code attempts < max} 일 때만 1 늘린다. 늘렸으면 true. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserve(String sessionId, AttemptPurpose purpose, int max) {
        return reserveNumber(sessionId, purpose, max) > 0;
    }

    /**
     * {@link #reserve} 와 같지만 예약한 시도 번호(1부터)를 돌려준다. 한도에 닿았거나 잠겨 있으면 0.
     * 조건부 UPDATE 가 행 잠금을 잡은 같은 트랜잭션에서 읽으므로 번호는 병렬 요청끼리 겹치지 않는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int reserveAttempt(String sessionId, AttemptPurpose purpose, int max) {
        return reserveNumber(sessionId, purpose, max);
    }

    /** 예약을 되돌린다(0 아래로는 내려가지 않음). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void release(String sessionId, AttemptPurpose purpose) {
        jdbc.update("UPDATE session_attempt_counter SET attempts = attempts - 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE session_id = ? AND purpose = ? AND attempts > 0", sessionId, purpose.name());
    }

    /** 횟수를 0 으로. 잠금은 그대로 둔다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reset(String sessionId, AttemptPurpose purpose) {
        jdbc.update("UPDATE session_attempt_counter SET attempts = 0, updated_at = CURRENT_TIMESTAMP "
                + "WHERE session_id = ? AND purpose = ?", sessionId, purpose.name());
    }

    /** 한도에 도달했고 아직 잠기지 않았다면 잠그고 true. 병렬 요청 중 정확히 하나만 true 를 받는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean lockIfExhausted(String sessionId, AttemptPurpose purpose, int max) {
        return jdbc.update("UPDATE session_attempt_counter SET locked = TRUE, updated_at = CURRENT_TIMESTAMP "
                + "WHERE session_id = ? AND purpose = ? AND attempts >= ? AND locked = FALSE",
                sessionId, purpose.name(), max) == 1;
    }

    /** 행을 지운다(횟수와 잠금 모두 처음부터). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clear(String sessionId, AttemptPurpose purpose) {
        jdbc.update("DELETE FROM session_attempt_counter WHERE session_id = ? AND purpose = ?",
                sessionId, purpose.name());
    }

    private int reserveNumber(String sessionId, AttemptPurpose purpose, int max) {
        ensureRow(sessionId, purpose);
        int updated = jdbc.update("UPDATE session_attempt_counter SET attempts = attempts + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE session_id = ? AND purpose = ? AND locked = FALSE AND attempts < ?",
                sessionId, purpose.name(), max);
        if (updated != 1) {
            return 0;
        }
        return jdbc.queryForObject("SELECT attempts FROM session_attempt_counter WHERE session_id = ? AND purpose = ?",
                Integer.class, sessionId, purpose.name());
    }

    private void ensureRow(String sessionId, AttemptPurpose purpose) {
        jdbc.update("INSERT INTO session_attempt_counter (session_id, purpose, attempts, locked, updated_at) "
                + "VALUES (?, ?, 0, FALSE, CURRENT_TIMESTAMP) ON CONFLICT DO NOTHING",
                sessionId, purpose.name());
    }
}
