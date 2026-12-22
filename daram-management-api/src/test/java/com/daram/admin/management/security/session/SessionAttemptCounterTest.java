package com.daram.admin.management.security.session;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 세션 단위 시도 횟수({@code session_attempt_counter})의 상태 전이. 모든 전이는 조건부 UPDATE 한 문장이고
 * 요청 트랜잭션과 별개로 즉시 커밋된다. 정리 작업 검증에 실제 세션 저장소가 필요해 Spring Session 을 켠다.
 * 테스트마다 새 세션 ID 를 써서 서로 영향을 주지 않는다.
 */
@SpringBootTest(properties = "spring.autoconfigure.exclude=")
class SessionAttemptCounterTest {

    private static final int MAX = 5;
    private static final AttemptPurpose P = AttemptPurpose.REAUTH_OTP;

    @Autowired private SessionAttemptCounter counter;
    @Autowired private SessionAttemptCounterCleanup cleanup;
    @Autowired private FindByIndexNameSessionRepository<? extends Session> sessions;
    @Autowired private TransactionTemplate tx;
    @Autowired private JdbcTemplate jdbc;

    private static String newId() {
        return "t-" + UUID.randomUUID();
    }

    private int trues(String id, int calls) {
        int n = 0;
        for (int i = 0; i < calls; i++) {
            if (counter.reserve(id, P, MAX)) {
                n++;
            }
        }
        return n;
    }

    /** 세션 저장소에 실제 세션 하나를 저장하고 ID 를 돌려준다. */
    private static <S extends Session> String createSavedSession(SessionRepository<S> repository) {
        S session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private int attempts(String id) {
        return jdbc.queryForObject("SELECT attempts FROM session_attempt_counter WHERE session_id = ? AND purpose = ?",
                Integer.class, id, P.name());
    }

    @Test
    void reserve는_한도까지만_true다() {
        String id = newId();
        for (int i = 0; i < MAX; i++) {
            assertThat(counter.reserve(id, P, MAX)).as("reserve #%d", i + 1).isTrue();
        }
        assertThat(counter.reserve(id, P, MAX)).isFalse();
    }

    @Test
    void 용도가_다르면_따로_센다() {
        String id = newId();
        assertThat(trues(id, MAX)).isEqualTo(MAX);
        assertThat(counter.reserve(id, AttemptPurpose.OTP_REISSUE, MAX)).isTrue();
    }

    @Test
    void release는_0_아래로_내려가지_않는다() {
        String id = newId();
        counter.reserve(id, P, MAX);
        counter.release(id, P);
        counter.release(id, P);
        assertThat(attempts(id)).isZero();
        counter.release(newId(), P); // 행이 없어도 예외 없음
        assertThat(trues(id, MAX + 1)).isEqualTo(MAX);
    }

    @Test
    void lockIfExhausted는_한도에서_정확히_한_번_true다() {
        String id = newId();
        assertThat(trues(id, MAX - 1)).isEqualTo(MAX - 1);
        assertThat(counter.lockIfExhausted(id, P, MAX)).as("한도 전").isFalse();
        assertThat(counter.reserve(id, P, MAX)).isTrue();
        assertThat(counter.lockIfExhausted(id, P, MAX)).isTrue();
        assertThat(counter.lockIfExhausted(id, P, MAX)).isFalse();
    }

    @Test
    void 잠긴_뒤에는_reset해도_reserve가_false다() {
        String id = newId();
        trues(id, MAX);
        assertThat(counter.lockIfExhausted(id, P, MAX)).isTrue();
        counter.reset(id, P);
        assertThat(attempts(id)).isZero();
        assertThat(counter.reserve(id, P, MAX)).isFalse();
    }

    @Test
    void reset하면_다시_한도까지_센다() {
        String id = newId();
        trues(id, MAX - 1);
        counter.reset(id, P);
        assertThat(trues(id, MAX + 1)).isEqualTo(MAX);
    }

    @Test
    void 병렬_reserve_20개_중_true는_정확히_5개다() throws Exception {
        String id = newId();
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return counter.reserve(id, P, MAX);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            int ok = 0;
            for (Future<Boolean> f : results) {
                if (f.get(30, TimeUnit.SECONDS)) {
                    ok++;
                }
            }
            assertThat(ok).isEqualTo(MAX);
            assertThat(attempts(id)).isEqualTo(MAX);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 요청_트랜잭션이_롤백돼도_reserve는_남는다() {
        String id = newId();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            assertThat(counter.reserve(id, P, MAX)).isTrue();
            throw new IllegalStateException("요청 실패");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(trues(id, MAX + 1)).as("롤백 뒤 남은 횟수").isEqualTo(MAX - 1);
    }

    @Test
    void reserveAttempt는_예약한_번호를_돌려주고_한도에서_0이다() {
        String id = newId();
        AttemptPurpose p = AttemptPurpose.OTP_REISSUE;
        for (int i = 1; i <= MAX; i++) {
            assertThat(counter.reserveAttempt(id, p, MAX)).isEqualTo(i);
        }
        assertThat(counter.reserveAttempt(id, p, MAX)).isZero();
        counter.clear(id, p);
        assertThat(counter.reserveAttempt(id, p, MAX)).isEqualTo(1);
    }

    @Test
    void 병렬_reserveAttempt_번호는_1부터_5까지_한_번씩이다() throws Exception {
        String id = newId();
        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return counter.reserveAttempt(id, AttemptPurpose.OTP_REISSUE, MAX);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> numbers = new ArrayList<>();
            for (Future<Integer> f : results) {
                numbers.add(f.get(30, TimeUnit.SECONDS));
            }
            assertThat(numbers.stream().filter(x -> x > 0).sorted().toList()).containsExactly(1, 2, 3, 4, 5);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void clear하면_행이_지워진다() {
        String id = newId();
        counter.reserve(id, P, MAX);
        counter.clear(id, P);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_attempt_counter WHERE session_id = ?",
                Integer.class, id)).isZero();
    }

    @Test
    void cleanup은_세션이_없는_행만_지운다() {
        String live = createSavedSession(sessions);
        String orphan = newId();
        try {
            counter.reserve(live, P, MAX);
            counter.reserve(orphan, P, MAX);

            cleanup.cleanup();

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_attempt_counter WHERE session_id = ?",
                    Integer.class, live)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_attempt_counter WHERE session_id = ?",
                    Integer.class, orphan)).isZero();
        } finally {
            sessions.deleteById(live);
            counter.clear(live, P);
        }
    }

    @Test
    void 정리_스케줄이_꺼져_있으면_예약_실행은_아무것도_지우지_않는다() {
        // 테스트 application.yml 은 daram.session.attempt-cleanup.enabled=false: 공유 인메모리 DB 에서
        // 10분 뒤 스케줄이 다른 테스트의 시도 횟수 행을 지우지 않게 한다(cleanup() 직접 호출은 그대로 동작).
        String orphan = newId();
        try {
            counter.reserve(orphan, P, MAX);

            cleanup.scheduledCleanup();

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_attempt_counter WHERE session_id = ?",
                    Integer.class, orphan)).isEqualTo(1);
        } finally {
            counter.clear(orphan, P);
        }
    }
}
