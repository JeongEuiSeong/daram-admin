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
                "a@".repeat(5000), "://".repeat(3000));
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (int i = 0; i < 200; i++) {
                String out = ErrorTextSanitizer.sanitize(hostile.get(i % hostile.size()));
                assertThat(out.length()).isLessThanOrEqualTo(500);
            }
        });
    }
}
