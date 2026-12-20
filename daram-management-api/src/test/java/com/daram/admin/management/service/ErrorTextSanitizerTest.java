package com.daram.admin.management.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ErrorTextSanitizerTest {

    private static void assertMasked(String input, String... secretParts) {
        String out = ErrorTextSanitizer.sanitize(input);
        for (String part : secretParts) {
            assertThat(out).as("입력: " + input).doesNotContain(part);
        }
    }

    @Test
    @DisplayName("URL 사용자 정보의 비밀번호를 가린다")
    void urlUserInfo() {
        assertMasked("연결 실패 postgres://root:SECRETVAL@db:5432/app", "SECRETVAL");
        assertMasked("postgres://root:SECRETVAL@db.example.com/app 거부", "SECRETVAL");
        assertThat(ErrorTextSanitizer.sanitize("postgres://root:SECRETVAL@db:5432/app")).contains("db:5432/app");
    }

    @Test
    @DisplayName("따옴표·이스케이프 JSON과 파이썬 딕셔너리 값을 가린다")
    void quotedAndEscapedValues() {
        assertMasked("{'password': 'SECa SECb'}", "SECa", "SECb");
        assertMasked("{\\\"password\\\":\\\"SECRETVAL\\\"}", "SECRETVAL");
        assertMasked("password=\"SECa \\\" SECb\"", "SECa", "SECb");
        assertMasked("{\"password\":\"SEC\\\"TAIL\"}", "SEC", "TAIL");
        assertMasked("api_key: \"K-9988\" pwd='p w' 끝", "K-9988", "p w");
    }

    @Test
    @DisplayName("Authorization 헤더는 줄 끝까지 가린다")
    void authorizationHeaderWholeLine() {
        assertMasked("authorization: ApiKey SECRETVAL", "SECRETVAL");
        assertMasked("Authorization: Digest username=\"u\", response=\"SECRETVAL\"", "SECRETVAL");
        assertMasked("Authorization: Bearer eyJhbGciOi.payload.sig", "eyJhbGciOi", "payload");
    }

    @Test
    @DisplayName("키 이름 변형, XML 태그, 명령행 옵션도 가린다")
    void keyNameVariants() {
        assertMasked("accessKey=SECRETVAL", "SECRETVAL");
        assertMasked("access_key: SECRETVAL", "SECRETVAL");
        assertMasked("private_key=SECRETVAL", "SECRETVAL");
        assertMasked("serviceKey=SECRETVAL", "SECRETVAL");
        assertMasked("<password>SECRETVAL</password>", "SECRETVAL");
        assertMasked("--password SECRETVAL", "SECRETVAL");
        assertMasked("--password=SECRETVAL", "SECRETVAL");
        assertMasked("token=AbCdEf123456 끝", "AbCdEf123456");
    }

    @Test
    @DisplayName("일반 문장과 스택 트레이스는 그대로 읽힌다")
    void ordinaryTextUnchanged() {
        for (String text : List.of(
                "Connection refused: db:5432 after 3 retries",
                "java.lang.IllegalStateException: step monkey=banana failed",
                "\tat com.daram.batch.SyncJob.run(SyncJob.java:42)",
                "처리 실패: 건수=12 사유: 시간 초과")) {
            assertThat(ErrorTextSanitizer.sanitize(text)).isEqualTo(text);
        }
    }

    @Test
    @DisplayName("500자로 자르기 전에 가리므로 잘린 지점에도 비밀이 없다")
    void maskedBeforeCut() {
        String out = ErrorTextSanitizer.sanitize("x".repeat(100) + " password=SuperSecret123 " + "y ".repeat(600));
        assertThat(out).hasSizeLessThanOrEqualTo(500).doesNotContain("Super", "Secret");
    }

    @Test
    @DisplayName("원문이 아주 길면 4000자에서 자르고 끝에 걸린 토큰은 버린다")
    void rawInputIsBoundedWithoutHalfSecret() {
        String raw = "a ".repeat(1999) + "postgres://root:SECRETVAL@db";
        assertThat(raw.length()).isGreaterThan(4000 - 5);
        String longRaw = raw + " z".repeat(100);
        assertMasked(longRaw.substring(0, 4010), "SECR");
        assertMasked("a ".repeat(1995) + "postgres://root:SECRETVAL@db " + "b ".repeat(300), "SECR");
    }

    @Test
    @DisplayName("악의적으로 긴 입력 200건을 합쳐 2초 안에 처리한다")
    void hostileInputsAreFast() {
        List<String> hostile = List.of(
                "token".repeat(2000), "a".repeat(10_000), "password".repeat(1250),
                "\"".repeat(10_000), "\\".repeat(10_000), "password=\"".repeat(1000),
                "a@".repeat(5000), "://".repeat(3000),
                "a".repeat(200) + " ", ("b".repeat(200) + " ").repeat(50), "=".repeat(10_000), "a=".repeat(5000),
                "'".repeat(10_000), "\\\"".repeat(5000), "@".repeat(10_000), "password=\"" + "pin ".repeat(2500),
                "\"" + "pin ".repeat(2500), "x=\"" + "pin ".repeat(2500), "--password ".repeat(900),
                "Bearer ".repeat(1500), "<a>".repeat(3000), "<password>".repeat(1000));
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (int i = 0; i < 200; i++) {
                String out = ErrorTextSanitizer.sanitize(hostile.get(i % hostile.size()));
                assertThat(out.length()).isLessThanOrEqualTo(500);
            }
        });
    }

    private static final String X = "a".repeat(190);

    @Test
    @DisplayName("긴 덩어리 안의 비밀도 이름이 살아 있는 동안 가린다")
    void secretsInsideLongRunsAreMasked() {
        assertMasked("{\"url\":\"" + X + "\",\"Authorization\":\"Bearer SECRETVAL\"}", "SECRETVAL");
        assertMasked("{\"url\":\"" + X + "\",\"password\": \"SECRETVAL\"}", "SECRETVAL");
        assertMasked("{\"url\":\"" + X + "\",\"password\":\"SECa SECb\"}", "SECa", "SECb");
        assertMasked(X + ",--password SECRETVAL", "SECRETVAL");
        assertMasked("호출 Bearer SECRETVAL 거부, basic SECRETVAL2 거부", "SECRETVAL");
    }

    @Test
    @DisplayName("한 단어로 붙여 쓴 비밀 이름도 가린다")
    void oneWordNames() {
        for (String name : List.of("PGPASSWORD=", "dbpassword=", "DBPassword=", "mypassword=", "clientsecret=",
                "accesstoken: ", "authtoken: ", "password1=", "MY_API_KEY=", "apikey=")) {
            assertMasked("접속 " + name + "SECRETVAL 끝", "SECRETVAL");
        }
        assertThat(ErrorTextSanitizer.sanitize("step monkey=banana keyboard=azerty")).isEqualTo("step monkey=banana keyboard=azerty");
    }

    @Test
    @DisplayName("값의 따옴표는 그대로 두어 JSON이 유효하고 필드명 마스킹도 이어진다")
    void quotesArePreserved() {
        String out = ErrorTextSanitizer.sanitize("{\"password\":\"p\",\"ssn\":\"SECRETVAL\",\"securityCode\":\"SECRETVAL\"}");
        assertThat(out).doesNotContain("SECRETVAL").contains("\"password\":\"********\"");
        assertThat(ErrorTextSanitizer.sanitize("pwd='abc' x")).isEqualTo("pwd='********' x");
        String longJson = "{\"password\":\"p\",\"ssn\":\"SECRETVAL\",\"securityCode\":\"SECRETVAL\",\"note\":\"" + X + X + "\"}";
        assertMasked(longJson, "SECRETVAL");
    }

    @Test
    @DisplayName("긴 덩어리는 앞부분을 남기고 생략 표시를 붙인다")
    void longRunKeepsHead() {
        String body = "{\"timestamp\":\"2026-12-20T01:00:00.000+00:00\",\"status\":500,\"error\":\"Internal_Server_Error\","
                + "\"message\":\"" + "m".repeat(120) + "\",\"path\":\"/api/v1/mcp/batch-summary\"}";
        assertThat(body.length()).isBetween(230, 300);
        assertThat(ErrorTextSanitizer.sanitize(body)).contains("\"status\":500", "Internal_Server_Error", "[긴 문자열 생략]");

        String serviceKey = "Kx9Zq".repeat(19) + "Kx9Z";
        assertThat(serviceKey).hasSize(99);
        String url = "GET https://api.example.org/v1/items/search?serviceKey=" + serviceKey + "&page=1&size=10&q=" + "z".repeat(120);
        String out = ErrorTextSanitizer.sanitize(url);
        assertThat(out).contains("api.example.org/v1/items/search").doesNotContain("Kx9Zq");
    }

    @Test
    @DisplayName("잘린 앞부분이 이메일 등 가려질 값의 조각을 드러내지 않는다")
    void cutHeadNeverExposesPartialValues() {
        String run = "u/" + "x".repeat(125) + "/alice.smith@example.com/" + "z".repeat(100);
        String out = ErrorTextSanitizer.sanitize(run);
        assertThat(out).contains("x".repeat(100)).doesNotContain("alice", "smith", "@exa");
        String insideHead = "u/" + "x".repeat(20) + "/alice.smith@example.com/" + "z".repeat(200);
        assertThat(ErrorTextSanitizer.sanitize(insideHead)).doesNotContain("alice.smith").contains("x".repeat(20));
    }

    @Test
    @DisplayName("닫는 따옴표가 없으면 글 끝까지 가린다")
    void unclosedQuoteMasksToEnd() {
        assertMasked("password=\"SECa SECb", "SECa", "SECb");
        assertMasked("{\"password\":\"SECa SECb 그리고 SECc", "SECa", "SECb", "SECc");
        assertMasked("pwd='SECa SECb", "SECa", "SECb");
        assertMasked("{\\\"password\\\":\\\"SECa SECb", "SECa", "SECb");
    }
}
