package com.daram.admin.management.security.session;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/**
 * 세션이 만료·삭제된 뒤 남은 {@code session_attempt_counter} 행을 10분마다 지운다(테이블에 FK 가 없으므로).
 * 모든 pod 에서 돌아도 세션이 없는 행만 지우므로 안전하다. Spring Session JDBC 가 꺼져 있으면(테스트 기본)
 * {@code SPRING_SESSION} 이 진짜 세션 목록이 아니므로 아무것도 하지 않는다.
 * {@code daram.session.attempt-cleanup.enabled=false}(테스트 설정)면 예약 실행만 끈다: 공유 인메모리 DB 를 쓰는
 * 캐시된 테스트 컨텍스트에서 10분 뒤 스케줄이 실행 중인 다른 테스트의 시도 횟수 행을 지우지 않게 한다.
 * {@link #cleanup()} 직접 호출은 그대로 동작한다.
 */
@Slf4j
@Component
public class SessionAttemptCounterCleanup {

    static final long INTERVAL_MS = 600_000;

    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final boolean scheduleEnabled;

    public SessionAttemptCounterCleanup(JdbcTemplate jdbc,
                                        ObjectProvider<FindByIndexNameSessionRepository<? extends Session>> repository,
                                        @Value("${daram.session.attempt-cleanup.enabled:true}") boolean scheduleEnabled) {
        this.jdbc = jdbc;
        this.enabled = repository.getIfAvailable() != null;
        this.scheduleEnabled = scheduleEnabled;
    }

    /** 첫 실행도 10분 뒤: 기동 직후 실행이 다른 작업(예: 테스트)과 겹치지 않게 한다. */
    @Scheduled(fixedDelay = INTERVAL_MS, initialDelay = INTERVAL_MS)
    public void scheduledCleanup() {
        if (!scheduleEnabled) {
            return;
        }
        cleanup();
    }

    public void cleanup() {
        if (!enabled) {
            return;
        }
        int deleted = jdbc.update("DELETE FROM session_attempt_counter "
                + "WHERE session_id NOT IN (SELECT SESSION_ID FROM SPRING_SESSION)");
        if (deleted > 0) {
            log.info("[시도 횟수 정리] 세션이 없는 시도 횟수 {}건 삭제", deleted);
        }
    }
}
