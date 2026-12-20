package com.daram.admin.management.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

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

    // ---- 회귀 방지: 모든 라운드의 비밀 표기를 한곳에 모은 코퍼스 ----

    /** 가려져야 하는 문장과, 결과에 나타나면 안 되는 비밀 조각들. */
    record Shape(String text, String... secrets) {
        @Override
        public String toString() {
            return text;
        }
    }

    private static final String ESC = "\u001b";

    static Stream<Shape> corpus() {
        return Stream.of(
                // 원래 목록과 1~2라운드
                new Shape("password=SuperSecret123", "SuperSecret", "Super", "Secret"),
                new Shape("token=AbCdEf123456", "AbCdEf123456"),
                new Shape("api_key: \"K-9988\"", "K-9988"),
                new Shape("pwd='p w'", "p w"),
                new Shape("Authorization: Bearer eyJhbGciOi.payload.sig", "eyJhbGciOi", "payload"),
                new Shape("postgres://root:SECRETVAL@db:5432/app", "SECRETVAL"),
                new Shape("postgres://root:SECRETVAL@db.example.com/app", "SECRETVAL"),
                new Shape("{'password': 'SECa SECb'}", "SECa", "SECb"),
                new Shape("{\\\"password\\\":\\\"SECRETVAL\\\"}", "SECRETVAL"),
                new Shape("password=\"SECa \\\" SECb\"", "SECa", "SECb"),
                new Shape("{\"password\":\"SEC\\\"TAIL\"}", "SEC", "TAIL"),
                new Shape("authorization: ApiKey SECRETVAL", "SECRETVAL"),
                new Shape("Authorization: Digest username=\"u\", response=\"SECRETVAL\"", "SECRETVAL"),
                new Shape("accessKey=SECRETVAL", "SECRETVAL"),
                new Shape("access_key: SECRETVAL", "SECRETVAL"),
                new Shape("private_key=SECRETVAL", "SECRETVAL"),
                new Shape("serviceKey=SECRETVAL", "SECRETVAL"),
                new Shape("<password>SECRETVAL</password>", "SECRETVAL"),
                new Shape("--password SECRETVAL", "SECRETVAL"),
                new Shape("--password=SECRETVAL", "SECRETVAL"),
                new Shape("PGPASSWORD=SECRETVAL", "SECRETVAL"),
                new Shape("dbpassword=SECRETVAL", "SECRETVAL"),
                new Shape("DBPassword=SECRETVAL", "SECRETVAL"),
                new Shape("mypassword=SECRETVAL", "SECRETVAL"),
                new Shape("clientsecret=SECRETVAL", "SECRETVAL"),
                new Shape("accesstoken:SECRETVAL", "SECRETVAL"),
                new Shape("authtoken:SECRETVAL", "SECRETVAL"),
                new Shape("password1=SECRETVAL", "SECRETVAL"),
                new Shape("{\"password\":\"p\",\"ssn\":\"SECRETVAL\",\"securityCode\":\"SECRETVAL\"}", "SECRETVAL"),
                new Shape("password=\"SECa SECb", "SECa", "SECb"),
                new Shape("{\"password\":\"SECa SECb 그리고 SECc", "SECa", "SECb", "SECc"),
                new Shape("pwd='SECa SECb", "SECa", "SECb"),
                new Shape("Bearer SECRETVAL", "SECRETVAL"),
                new Shape("basic SECRETVAL", "SECRETVAL"),
                // 3라운드: Bearer/Basic 뒤에 비밀의 이름이 오는 경우
                new Shape("Invalid Bearer token: SECRETVAL", "SECRETVAL"),
                new Shape("401 invalid bearer token: 'SECRETVAL'", "SECRETVAL"),
                new Shape("Bearer token = SECRETVAL rejected", "SECRETVAL"),
                new Shape("Bearer access_token: SECRETVAL", "SECRETVAL"),
                new Shape("Basic password: SECRETVAL", "SECRETVAL"),
                new Shape("{\"error\":\"invalid Bearer token\",\"token\": \"SECRETVAL\"}", "SECRETVAL"),
                new Shape("{\"header\":\"Bearer abc\",\"password\": \"SECRETVAL\"}", "SECRETVAL"),
                new Shape("{\"header\":\"Bearer abc\",\"password\":\"SECa SECb\"}", "SECa", "SECb"),
                new Shape("token=Bearer SECRETVAL", "SECRETVAL"),
                new Shape("\"Authorization\":\"Bearer SECRETVAL\"", "SECRETVAL"),
                // 3라운드: 따옴표 없는 값은 다음 이름 앞에서 멈춘다
                new Shape("{\"password\":123,\"token\": \"SECRETVAL\"}", "SECRETVAL"),
                new Shape("password=abc,token=SECRETVAL", "SECRETVAL"),
                new Shape("password=abc;secret=SECRETVAL&pwd=SECb", "SECRETVAL", "SECb"),
                new Shape("password=abc,def", "abc", "def"),
                // 3라운드: URL 사용자 정보, 이름 변형
                new Shape(ESC + "[31mpostgres://root:SECRETVAL@db:5432/app", "SECRETVAL"),
                new Shape("1postgres://root:SECRETVAL@db:5432/app", "SECRETVAL"),
                new Shape("-postgres://root:SECRETVAL@db:5432/app", "SECRETVAL"),
                new Shape("+postgres://root:SECRETVAL@db:5432/app", "SECRETVAL"),
                new Shape(".postgres://root:SECRETVAL@db:5432/app", "SECRETVAL"),
                new Shape("authKey=SECRETVAL", "SECRETVAL"),
                new Shape("signature=SECRETVAL", "SECRETVAL"),
                new Shape("cvv2=SECRETVAL", "SECRETVAL"),
                new Shape("X-Authorization: SECRETVAL", "SECRETVAL"),
                new Shape("xauthorization: SECRETVAL", "SECRETVAL"),
                new Shape("pass=SECRETVAL", "SECRETVAL"),
                new Shape("DBPASS=SECRETVAL", "SECRETVAL"),
                new Shape("https://h.example/a?key=SECRETVAL&x=1", "SECRETVAL"),
                new Shape("https://h.example/a?x=1&key=SECRETVAL", "SECRETVAL"));
    }

    @ParameterizedTest
    @MethodSource("corpus")
    @DisplayName("코퍼스: 그대로, 긴 덩어리 안에서, 뒤에 두 번째 비밀이 붙어도 가려진다")
    void corpusShapesAreMaskedInEveryContext(Shape shape) {
        List<String> contexts = new ArrayList<>();
        contexts.add(shape.text());
        String longRun = "a".repeat(210);
        contexts.add(longRun + " " + shape.text() + " " + longRun);
        contexts.add(X + "," + shape.text() + "," + X);
        contexts.add(shape.text() + " password=SECOND2");
        contexts.add(shape.text() + ",\"token\":\"SECOND2\"");
        contexts.add(shape.text() + ",token=SECOND2");
        for (String context : contexts) {
            String out = ErrorTextSanitizer.sanitize(context);
            for (String secret : shape.secrets()) {
                assertThat(out).as("입력: " + context).doesNotContain(secret);
            }
            // 앞 비밀이 따옴표를 닫지 않는 경우는 글 끝까지 가려지고, 그 밖에는 두 번째 비밀도 가려져야 한다.
            assertThat(out).as("입력: " + context).doesNotContain("SECOND2");
        }
    }

    @Test
    @DisplayName("일반 문장은 그대로 읽힌다")
    void moreOrdinaryTextUnchanged() {
        for (String text : List.of(
                "Connection refused: db:5432 after 3 retries",
                "java.lang.IllegalStateException: step monkey=banana failed",
                "Press key=enter to continue; bypass=true compass=north errno=2",
                "invalid scheme, expected header",
                "HTTP 401 Unauthorized at https://api.example.org/v1/items?page=2&size=10",
                "\tat com.daram.batch.SyncJob.run(SyncJob.java:42)",
                "처리 실패: 건수=12 사유: 시간 초과")) {
            assertThat(ErrorTextSanitizer.sanitize(text)).as(text).isEqualTo(text);
        }
    }

    // ---- 무작위 조합 ----

    /**
     * 고정 시드로 조각(이름, 구분자, 따옴표, Bearer/Basic, 쉼표, 중괄호, 채움말)을 이어 붙여도
     * 이름이 붙은 공백 없는 비밀이 결과에 남지 않는지 본다. 비밀은 모두 "ZQ"로 시작하고 채움말에는 "ZQ"가 없다.
     * 제외하는 알려진 한계: 공백이 든 따옴표 없는 값, 이름 없는 비밀, 값에 쉼표+이름=이 들어간 따옴표 없는 값.
     */
    @Test
    @DisplayName("고정 시드 무작위 조합에서도 이름 붙은 비밀은 남지 않는다")
    void randomCombinationsNeverLeakLabelledSecrets() {
        String[] labels = {"password", "token", "access_token", "PGPASSWORD", "apiKey", "api_key", "authKey", "secret",
                "clientsecret", "serviceKey", "pass", "DBPASS", "cvv2", "signature", "pwd", "ssn", "securityCode",
                "credential", "passphrase", "accountNumber"};
        String[] separators = {"=", ":", " = ", ": ", ":  ", "= "};
        String[] quotes = {"", "", "\"", "'"};
        String[] joiners = {" ", ", ", ",", ";", "&", " {", "},{", "} ", " ", ", \""};
        String[] fillers = {"some text", "Bearer", "Basic", "invalid Bearer token", "Bearer abc", "basic authentication failed",
                "a".repeat(190), "{", "}", "\"url\":\"http://h.example/x\"", "step=3", "monkey=banana", "key=enter"};
        Random random = new Random(20261220L);
        int combos = 20_000;
        long start = System.nanoTime();
        for (int i = 0; i < combos; i++) {
            StringBuilder sb = new StringBuilder();
            int pieces = 1 + random.nextInt(4);
            for (int p = 0; p < pieces; p++) {
                if (p > 0) {
                    sb.append(joiners[random.nextInt(joiners.length)]);
                }
                if (random.nextInt(3) == 0) {
                    sb.append(fillers[random.nextInt(fillers.length)]);
                    sb.append(random.nextBoolean() ? " " : ",");
                }
                String secret = "ZQ" + Long.toString(random.nextLong() & Long.MAX_VALUE, 36).toUpperCase();
                String q = quotes[random.nextInt(quotes.length)];
                boolean quotedName = random.nextInt(4) == 0;
                String name = labels[random.nextInt(labels.length)];
                if (quotedName) {
                    sb.append('"').append(name).append('"');
                } else {
                    sb.append(name);
                }
                String sep = quotedName && random.nextBoolean() ? ":" : separators[random.nextInt(separators.length)];
                sb.append(sep);
                if (random.nextInt(5) == 0) {
                    sb.append(random.nextBoolean() ? "Bearer " : "Basic ");
                }
                sb.append(q).append(secret).append(q);
            }
            String text = sb.toString();
            String out = ErrorTextSanitizer.sanitize(text);
            assertThat(out).as("조합 #" + i + ": " + text).doesNotContain("ZQ");
        }
        assertThat((System.nanoTime() - start) / 1_000_000).as("20,000건 처리 시간(ms)").isLessThan(8_000);
    }
}
