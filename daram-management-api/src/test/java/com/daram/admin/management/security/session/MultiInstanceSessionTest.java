package com.daram.admin.management.security.session;

import com.daram.admin.management.security.totp.TotpUtil;
import com.daram.admin.management.support.HttpLoginClient;
import com.daram.admin.management.support.TwoInstanceCluster;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 관리 서버 인스턴스 두 개(A=0, B=1)가 같은 DB 의 세션을 공유할 때 로그인 유지·중복 로그인 차단·강제 퇴출이
 * 인스턴스를 넘어 동작하는지 실제 HTTP 와 쿠키로 확인한다. 쿠키는 직접 들고 두 인스턴스에 번갈아 보낸다.
 * 테스트마다 새 사용자를 만들어 서로 영향을 주지 않게 한다(클러스터 DB 는 이 클래스 전용).
 */
class MultiInstanceSessionTest {

    private static final int A = 0;
    private static final int B = 1;
    /** 테스트 전용 사용자 비밀번호(복잡도 규칙 충족). 출력하지 않는다. */
    private static final String USER_PASSWORD = "Cluster2026!#Pw";
    private static final String NEW_PASSWORD = "Rotated2026!#Pw";
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static TwoInstanceCluster cluster;
    private static JdbcTemplate jdbc;
    private static HttpLoginClient client;

    private String username;

    @BeforeAll
    static void startCluster() {
        cluster = TwoInstanceCluster.start();
        jdbc = cluster.jdbc();
        client = new HttpLoginClient(jdbc);
    }

    @AfterAll
    static void stopCluster() {
        if (cluster != null) {
            cluster.close();
        }
    }

    @BeforeEach
    void createUser() {
        username = "mi" + SEQ.incrementAndGet() + "user";
        String admin = client.loginAdmin(url(B)).cookie();
        HttpResponse<String> res = client.postJson(url(B), "/api/v1/auth/users",
                Map.of("username", username, "password", USER_PASSWORD, "email", username + "@example.test",
                        "memberships", List.of(), "superAdmin", false), admin);
        assertThat(res.statusCode()).as("create user").isEqualTo(200);
    }

    @Test
    void A에서_로그인하면_B에서도_로그인_상태다() {
        String cookie = login(A);

        assertThat(sessionStatus(B, cookie)).isEqualTo(200);
    }

    @Test
    void 일단계는_A_2단계는_B에서_해도_로그인된다() {
        client.login(url(A), username, USER_PASSWORD); // OTP 등록(최초 로그인)

        HttpResponse<String> step1 = client.postJson(url(A), "/api/v1/auth/login/step1",
                Map.of("username", username, "password", USER_PASSWORD), null);
        assertThat(step1.statusCode()).isEqualTo(200);
        String preAuth = HttpLoginClient.sessionCookie(step1).orElseThrow();

        HttpResponse<String> step2 = client.postJson(url(B), "/api/v1/auth/login/step2",
                Map.of("username", username, "otpCode", currentCode()), preAuth);
        assertThat(step2.statusCode()).isEqualTo(200);
        String cookie = HttpLoginClient.sessionCookie(step2).orElseThrow();

        assertThat(sessionStatus(A, cookie)).isEqualTo(200);
        assertThat(sessionStatus(B, cookie)).isEqualTo(200);
    }

    @Test
    void 같은_사용자가_B에서_다시_로그인하면_A의_세션은_401이다() {
        String first = login(A);
        String second = login(B);

        assertThat(sessionStatus(A, first)).isEqualTo(401);
        assertThat(sessionStatus(A, second)).isEqualTo(200);
        assertThat(principalRows()).isEqualTo(1);
    }

    @Test
    void 관리자가_B에서_계정을_잠그면_A의_세션은_401이다() {
        // 관리자의 강제 퇴출 경로(forceExpireUser): 임시 비밀번호 발급. 계정 상태(ACTIVE)는 그대로라
        // 세션이 끊기는 이유는 세션 삭제뿐이다.
        String userCookie = login(A);
        String admin = client.loginAdmin(url(B)).cookie();

        HttpResponse<String> res = client.postJson(url(B), "/api/v1/auth/users/" + userId() + "/reset-password",
                Map.of(), admin);
        assertThat(res.statusCode()).isEqualTo(200);

        assertThat(sessionRowExists(userCookie)).as("강제 퇴출 즉시 세션 행이 지워진다").isFalse();
        assertThat(sessionStatus(A, userCookie)).isEqualTo(401);
    }

    @Test
    void B에서_사용자를_삭제하면_A의_그_사용자_세션은_401이다() {
        String userCookie = login(A);
        String admin = client.loginAdmin(url(B)).cookie();

        HttpResponse<String> res = client.send(HttpRequest.newBuilder(
                URI.create(url(B) + "/api/v1/auth/users/" + userId())).DELETE(), admin);
        assertThat(res.statusCode()).isEqualTo(200);

        assertThat(sessionRowExists(userCookie)).as("삭제 즉시 세션 행도 지워진다").isFalse();
        assertThat(sessionStatus(A, userCookie)).isEqualTo(401);
    }

    @Test
    void A에서_로그아웃하면_B에서도_401이다() {
        String cookie = login(A);

        assertThat(client.postJson(url(A), "/api/v1/auth/logout", Map.of(), cookie).statusCode()).isEqualTo(200);

        assertThat(sessionStatus(B, cookie)).isEqualTo(401);
    }

    @Test
    void A에서_비밀번호를_바꾸면_새_쿠키로_B에서_200_이전_쿠키는_401이다() {
        String oldCookie = login(A);

        HttpResponse<String> res = client.postJson(url(A), "/api/v1/auth/me/password",
                Map.of("currentPassword", USER_PASSWORD, "newPassword", NEW_PASSWORD), oldCookie);
        assertThat(res.statusCode()).isEqualTo(200);
        String newCookie = HttpLoginClient.sessionCookie(res).orElseThrow();
        assertThat(newCookie).isNotEqualTo(oldCookie);

        assertThat(sessionStatus(B, newCookie)).isEqualTo(200);
        assertThat(sessionStatus(B, oldCookie)).isEqualTo(401);
        assertThat(principalRows()).isEqualTo(1);
    }

    @Test
    void 같은_사용자가_두_인스턴스에서_동시에_로그인하면_살아남는_세션은_하나다() throws Exception {
        String earlier = login(A); // OTP 등록 + 기존 세션 하나

        String preA = step1(A);
        String preB = step1(B);
        String code = currentCode();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<HttpResponse<String>> fa = pool.submit(() -> step2(A, preA, code, ready, go));
            Future<HttpResponse<String>> fb = pool.submit(() -> step2(B, preB, code, ready, go));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            HttpResponse<String> ra = fa.get(30, TimeUnit.SECONDS);
            HttpResponse<String> rb = fb.get(30, TimeUnit.SECONDS);

            // 한쪽이라도 로그인에 실패하면 경쟁이 일어나지 않은 것이라 이 테스트는 의미가 없다.
            assertThat(ra.statusCode()).as("login on A").isEqualTo(200);
            assertThat(rb.statusCode()).as("login on B").isEqualTo(200);

            String ca = HttpLoginClient.sessionCookie(ra).orElseThrow();
            String cb = HttpLoginClient.sessionCookie(rb).orElseThrow();
            int alive = (sessionStatus(A, ca) == 200 ? 1 : 0) + (sessionStatus(B, cb) == 200 ? 1 : 0);
            assertThat(alive).as("살아남은 세션 수").isEqualTo(1);
            assertThat(sessionStatus(A, earlier)).isEqualTo(401);
            assertThat(principalRows()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private HttpResponse<String> step2(int i, String preAuth, String code, CountDownLatch ready, CountDownLatch go)
            throws InterruptedException {
        ready.countDown();
        go.await();
        return client.postJson(url(i), "/api/v1/auth/login/step2",
                Map.of("username", username, "otpCode", code), preAuth);
    }

    private String step1(int i) {
        HttpResponse<String> res = client.postJson(url(i), "/api/v1/auth/login/step1",
                Map.of("username", username, "password", USER_PASSWORD), null);
        assertThat(res.statusCode()).isEqualTo(200);
        return HttpLoginClient.sessionCookie(res).orElseThrow();
    }

    private String login(int i) {
        return client.login(url(i), username, USER_PASSWORD).cookie();
    }

    private int sessionStatus(int i, String cookie) {
        return client.get(url(i), "/api/v1/auth/session", cookie).statusCode();
    }

    private int principalRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?",
                Integer.class, username);
    }

    private boolean sessionRowExists(String cookie) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = ?",
                Integer.class, HttpLoginClient.sessionIdOf(cookie)) > 0;
    }

    private long userId() {
        return jdbc.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    private String currentCode() {
        String secret = jdbc.queryForObject("SELECT otp_secret FROM users WHERE username = ?", String.class, username);
        return String.format("%06d", TotpUtil.generateCurrentCode(secret));
    }

    private static String url(int i) {
        return cluster.baseUrl(i);
    }
}
