package com.daram.admin.management.security.session;

import com.daram.admin.management.security.totp.TotpUtil;
import com.daram.admin.management.support.HttpLoginClient;
import com.daram.admin.management.support.TwoInstanceCluster;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 세션 단위 시도 한도가 인스턴스 두 개(A=0, B=1)에 걸쳐서도 지켜지는지 실제 HTTP 와 쿠키로 확인한다.
 * 같은 쿠키를 A·B 에 번갈아/동시에 보내도 재인증 OTP 검증은 세션당 5회, 잠금 감사 로그는 1건이어야 한다.
 */
class MultiInstanceReauthLimitTest {

    private static final int A = 0;
    private static final int B = 1;
    private static final String PROJECT = "p-mi-reauth";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static TwoInstanceCluster cluster;
    private static JdbcTemplate jdbc;
    private static HttpLoginClient client;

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
    void archivedProject() {
        jdbc.update("INSERT INTO projects (project_key, name, status, archived_at, archived_by) VALUES (?, ?, 'ARCHIVED', ?, 'admin')",
                PROJECT, PROJECT, Timestamp.from(Instant.now().minus(Duration.ofDays(8))));
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM projects WHERE project_key = ?", PROJECT);
        client.resetOtpUse(HttpLoginClient.SEED_ADMIN);
    }

    @Test
    void 두_인스턴스에_병렬로_틀린_재인증_OTP를_보내도_검증은_5회_잠금은_1건이다() throws Exception {
        String cookie = client.loginAdmin(url(A)).cookie();
        client.resetOtpUse(HttpLoginClient.SEED_ADMIN);
        String wrong = wrongCode(adminSecret());
        long auditBefore = maxAuditId();

        int n = 10;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int target = i % 2 == 0 ? A : B;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return deleteProject(target, wrong, cookie).statusCode();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<Integer> f : results) {
                statuses.add(f.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(statuses).allMatch(s -> s == 409 || s == 423 || s == 401);
        // 결정적 결과: 예약에 성공한 정확히 5개 요청만 OTP 를 검증한다. 그중 lockIfExhausted 를 처음 통과한 1개가 423,
        // 나머지 4개는 409. 예약하지 못한 5개는 423(한도) 또는 401(세션 파기 뒤)이다.
        assertThat(statuses.stream().filter(s -> s == 409).count()).as("409 응답 수").isEqualTo(4);
        assertThat(otpVerificationsSince(auditBefore)).as("OTP 검증 횟수(거부 감사 로그)").isEqualTo(5);
        assertThat(auditCount("REAUTH_OTP_LOCKOUT", auditBefore)).isEqualTo(1);
        assertThat(client.get(url(B), "/api/v1/auth/session", cookie).statusCode()).isEqualTo(401);
        assertThat(client.get(url(A), "/api/v1/auth/session", cookie).statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM projects WHERE project_key = ?", Integer.class, PROJECT))
                .isEqualTo(1);
    }

    @Test
    void 두_인스턴스에_번갈아_틀린_재인증_OTP를_5번_보내면_5번째에_잠긴다() throws Exception {
        String cookie = client.loginAdmin(url(A)).cookie();
        client.resetOtpUse(HttpLoginClient.SEED_ADMIN);
        String wrong = wrongCode(adminSecret());
        long auditBefore = maxAuditId();

        for (int i = 0; i < 4; i++) {
            assertThat(deleteProject(i % 2 == 0 ? A : B, wrong, cookie).statusCode()).as("attempt %d", i + 1)
                    .isEqualTo(409);
        }
        HttpResponse<String> fifth = deleteProject(B, wrong, cookie);
        assertThat(fifth.statusCode()).isEqualTo(423);
        assertThat(JSON.readTree(fifth.body()).get("error").asText()).isEqualTo("REAUTH_OTP_LOCKOUT");
        assertThat(auditCount("REAUTH_OTP_LOCKOUT", auditBefore)).isEqualTo(1);
        assertThat(client.get(url(A), "/api/v1/auth/session", cookie).statusCode()).isEqualTo(401);
    }

    @Test
    void OTP_재발급은_A에서_시작해_A_B_번갈아_5번_틀리면_처음부터_다시다() throws Exception {
        String cookie = client.loginAdmin(url(A)).cookie();
        client.resetOtpUse(HttpLoginClient.SEED_ADMIN);
        String current = String.format("%06d", TotpUtil.generateCurrentCode(adminSecret()));

        HttpResponse<String> start = client.postJson(url(A), "/api/v1/auth/me/otp/start",
                Map.of("currentPassword", HttpLoginClient.SEED_ADMIN_PASSWORD, "otpCode", current), cookie);
        assertThat(start.statusCode()).as("otp start").isEqualTo(200);
        String wrong = wrongCode(JSON.readTree(start.body()).get("otpSecret").asText());

        for (int i = 1; i <= 4; i++) {
            HttpResponse<String> res = confirm(i % 2 == 0 ? A : B, wrong, cookie);
            assertThat(res.statusCode()).as("confirm %d", i).isEqualTo(400);
            assertThat(message(res)).isEqualTo(String.format("새 OTP 번호가 올바르지 않습니다. (%d/5회)", i));
        }
        HttpResponse<String> fifth = confirm(B, wrong, cookie);
        assertThat(fifth.statusCode()).isEqualTo(400);
        assertThat(message(fifth)).isEqualTo("새 OTP 번호를 5번 틀렸습니다. 처음부터 다시 진행하세요.");

        HttpResponse<String> after = confirm(A, wrong, cookie);
        assertThat(after.statusCode()).as("대기값이 지워졌다").isEqualTo(410);
        assertThat(jdbc.queryForObject("SELECT attempts FROM session_attempt_counter WHERE session_id = ? AND purpose = 'OTP_REISSUE'",
                Integer.class, HttpLoginClient.sessionIdOf(cookie))).as("한도 상태는 다음 시작 전까지 남는다").isEqualTo(5);
    }

    @Test
    void OTP_재발급_확인을_두_인스턴스에_병렬로_틀리게_보내도_검증은_5회다() throws Exception {
        String cookie = client.loginAdmin(url(A)).cookie();
        client.resetOtpUse(HttpLoginClient.SEED_ADMIN);
        String current = String.format("%06d", TotpUtil.generateCurrentCode(adminSecret()));
        HttpResponse<String> start = client.postJson(url(A), "/api/v1/auth/me/otp/start",
                Map.of("currentPassword", HttpLoginClient.SEED_ADMIN_PASSWORD, "otpCode", current), cookie);
        assertThat(start.statusCode()).as("otp start").isEqualTo(200);
        String wrong = wrongCode(JSON.readTree(start.body()).get("otpSecret").asText());
        long auditBefore = maxAuditId();

        int n = 10;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int target = i % 2 == 0 ? A : B;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return confirm(target, wrong, cookie).statusCode();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<Integer> f : results) {
                statuses.add(f.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(statuses).allMatch(s -> s == 400 || s == 410);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'OTP_REISSUE_CONFIRM_FAILED' "
                + "AND target_id = ? AND id > ?", Integer.class, HttpLoginClient.SEED_ADMIN, auditBefore))
                .as("새 OTP 번호 검증 횟수(실패 감사 로그)").isEqualTo(5);
        assertThat(confirm(B, wrong, cookie).statusCode()).as("대기값이 지워졌다").isEqualTo(410);
    }

    private HttpResponse<String> confirm(int i, String code, String cookie) {
        return client.postJson(url(i), "/api/v1/auth/me/otp/confirm", Map.of("otpCode", code), cookie);
    }

    private HttpResponse<String> deleteProject(int i, String otp, String cookie) {
        try {
            String body = JSON.writeValueAsString(Map.of("confirmProjectKey", PROJECT, "otpCode", otp));
            return client.send(HttpRequest.newBuilder(URI.create(url(i) + "/api/v1/admin/projects/" + PROJECT))
                    .header("Content-Type", "application/json")
                    .method("DELETE", HttpRequest.BodyPublishers.ofString(body)), cookie);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String message(HttpResponse<String> res) throws Exception {
        return JSON.readTree(res.body()).get("message").asText();
    }

    private static String adminSecret() {
        return jdbc.queryForObject("SELECT otp_secret FROM users WHERE username = ?", String.class, HttpLoginClient.SEED_ADMIN);
    }

    /** 지금 유효한 코드와 다른 6자리(ProjectAdminControllerTest 의 wrongOtp 와 같은 방식). */
    private static String wrongCode(String secret) {
        return String.format("%06d", (TotpUtil.generateCurrentCode(secret) + 7) % 1_000_000);
    }

    private static long maxAuditId() {
        return jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM audit_logs", Long.class);
    }

    private static int auditCount(String action, long afterId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = ? AND target_id = ? AND id > ?",
                Integer.class, action, PROJECT, afterId);
    }

    /** OTP 검증이 실제로 일어나 틀린 횟수: 검증 실패마다 남는 DELETE_PROJECT_REJECTED(OTP 사유) 감사 로그 수. */
    private static int otpVerificationsSince(long afterId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'DELETE_PROJECT_REJECTED' AND target_id = ? "
                + "AND id > ? AND detail_json LIKE '%OTP%'", Integer.class, PROJECT, afterId);
    }

    private static String url(int i) {
        return cluster.baseUrl(i);
    }
}
