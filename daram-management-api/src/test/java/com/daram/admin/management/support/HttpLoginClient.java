package com.daram.admin.management.support;

import com.daram.admin.management.security.totp.TotpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * 실제 HTTP 로 2단계 로그인(/api/v1/auth/login/step1 → /login/step2)을 수행하는 테스트 도우미.
 * 쿠키 저장소를 쓰지 않고 세션 쿠키 값을 직접 돌려주므로, 같은 쿠키를 다른 인스턴스(baseUrl)에 그대로 보낼 수 있다.
 * OTP 는 DB 의 사용자 시크릿(없으면 1단계 응답의 신규 시크릿)으로 {@link TotpUtil#generateCurrentCode} 로 만든다.
 *
 * <p>OTP 재사용: 로그인 2단계는 직전 OTP 재사용을 검사하지 않으므로(재인증 경로만 검사) 같은 30초 안에 같은 사용자로
 * 여러 번 로그인해도 된다. 다만 로그인은 users.last_otp_code/last_otp_at 을 기록하므로, 이후 같은 코드로 재인증하는
 * 테스트가 있다면 {@link #resetOtpUse(String)} 로 지운다.
 * 비밀번호·OTP 시크릿·코드는 어떤 출력에도 남기지 않는다.
 */
public final class HttpLoginClient {

    public static final String SESSION_COOKIE = "DARAM_SESSION_ID";
    public static final String SEED_ADMIN = "admin";
    /** DataInitializer 가 넣는 admin 의 테스트용 비밀번호(AuthServiceTest 와 같은 값). */
    public static final String SEED_ADMIN_PASSWORD = "DaramMaster2026!#";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newHttpClient();
    private final JdbcTemplate jdbc;

    public HttpLoginClient(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 로그인 결과: 세션 쿠키 값(Set-Cookie 그대로)과 2단계 응답. */
    public record LoginResult(String cookie, HttpResponse<String> step2) {
    }

    /** 2단계 로그인을 끝까지 하고 세션 쿠키를 돌려준다. 어느 단계든 200 이 아니면 예외. */
    public LoginResult login(String baseUrl, String username, String password) {
        HttpResponse<String> step1 = postJson(baseUrl, "/api/v1/auth/login/step1",
                Map.of("username", username, "password", password), null);
        if (step1.statusCode() != 200) {
            throw new IllegalStateException("login step1 failed: HTTP " + step1.statusCode());
        }
        String cookie = sessionCookie(step1)
                .orElseThrow(() -> new IllegalStateException("login step1 returned no session cookie"));
        String secret = otpSecret(username, step1.body());
        String code = String.format("%06d", TotpUtil.generateCurrentCode(secret));

        HttpResponse<String> step2 = postJson(baseUrl, "/api/v1/auth/login/step2",
                Map.of("username", username, "otpCode", code), cookie);
        if (step2.statusCode() != 200) {
            throw new IllegalStateException("login step2 failed: HTTP " + step2.statusCode());
        }
        // 2단계는 세션 ID 를 바꾸므로 새 쿠키가 온다(세션 고정 방지).
        String finalCookie = sessionCookie(step2).orElse(cookie);
        return new LoginResult(finalCookie, step2);
    }

    /** seed admin 으로 로그인. */
    public LoginResult loginAdmin(String baseUrl) {
        return login(baseUrl, SEED_ADMIN, SEED_ADMIN_PASSWORD);
    }

    public HttpResponse<String> get(String baseUrl, String path, String cookie) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET(), cookie);
    }

    public HttpResponse<String> postJson(String baseUrl, String path, Object body, String cookie) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            return send(b, cookie);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** cookie 가 있으면 DARAM_SESSION_ID 로 붙여 보낸다. 다른 헤더는 호출자가 builder 에 넣는다. */
    public HttpResponse<String> send(HttpRequest.Builder builder, String cookie) {
        if (cookie != null) {
            builder.header("Cookie", SESSION_COOKIE + "=" + cookie);
        }
        try {
            return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 응답의 DARAM_SESSION_ID Set-Cookie 값. */
    public static Optional<String> sessionCookie(HttpResponse<?> response) {
        return sessionSetCookieHeader(response).map(h -> h.substring(SESSION_COOKIE.length() + 1).split(";", 2)[0]);
    }

    /** 응답의 DARAM_SESSION_ID Set-Cookie 헤더 전체(속성 포함). */
    public static Optional<String> sessionSetCookieHeader(HttpResponse<?> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(h -> h.startsWith(SESSION_COOKIE + "="))
                .reduce((first, second) -> second);
    }

    /** Spring Session 쿠키 값(Base64)을 SPRING_SESSION.SESSION_ID 로 바꾼다. */
    public static String sessionIdOf(String cookie) {
        return new String(Base64.getDecoder().decode(cookie));
    }

    /** 로그인이 남긴 OTP 사용 기록과 실패 횟수를 지운다(같은 DB 를 쓰는 다른 테스트 보호). */
    public void resetOtpUse(String username) {
        jdbc.update("UPDATE users SET last_otp_code = NULL, last_otp_at = NULL, failed_login_attempts = 0 WHERE username = ?",
                username);
    }

    private String otpSecret(String username, String step1Body) {
        try {
            JsonNode node = JSON.readTree(step1Body);
            if (node.hasNonNull("otpSecret")) {
                return node.get("otpSecret").asText();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return jdbc.queryForObject("SELECT otp_secret FROM users WHERE username = ?", String.class, username);
    }
}
