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
                "Bearer '".repeat(1200), "Basic a:".repeat(1200), "token=Bearer ".repeat(800), "a=\"".repeat(3000),
                "a='b=\"".repeat(1500), "password=" + "a:".repeat(5000), "password=" + "(".repeat(5000),
                "password=" + "a ".repeat(5000), "a" + " ".repeat(10_000), "password" + " ".repeat(10_000),
                "password=" + "<token>".repeat(1500), "<token ".repeat(1500), "password=" + "\\".repeat(10_000),
                "password=" + " \\\"".repeat(3000), "://a@".repeat(2000), "://" + "'@".repeat(5000),
                "password=x" + " '".repeat(5000), "--a ".repeat(2500), "password=|token=".repeat(600),
                "\n".repeat(10_000), "password=\n".repeat(1000), "pass=1 ".repeat(1500), "signature: a(".repeat(800),
                "a".repeat(200) + " ", ("b".repeat(200) + " ").repeat(50), "=".repeat(10_000), "a=".repeat(5000),
                "'".repeat(10_000), "\\\"".repeat(5000), "@".repeat(10_000), "password=\"" + "pin ".repeat(2500),
                "\"" + "pin ".repeat(2500), "x=\"" + "pin ".repeat(2500), "--password ".repeat(900),
                "Bearer ".repeat(1500), "<a>".repeat(3000), "<password>".repeat(1000),
                "eyJ".repeat(3400), "eyJa.".repeat(2000), "eyJa.b".repeat(1700), "eyJa ".repeat(2000), "eyJ-".repeat(2500),
                "dmk_".repeat(2500), "dk_a1B2c3D4_".repeat(850), "api ".repeat(2500), "api" + " ".repeat(10_000),
                "암호".repeat(5000), "암호 ".repeat(3400), "암호:".repeat(3400), "암호:\n".repeat(2500),
                "암호" + "\\".repeat(10_000), "암호:" + "a ".repeat(5000), "* ".repeat(5000), "*".repeat(10_000));
        // 공백 없는 4,000자 초과 입력은 통째로 버려지므로, 꼭 4,000자로 맞춘 것도 함께 돌린다.
        List<String> inputs = new ArrayList<>(hostile);
        hostile.forEach(text -> inputs.add(text.substring(0, Math.min(text.length(), 4000))));
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (int i = 0; i < 200; i++) {
                String out = ErrorTextSanitizer.sanitize(inputs.get(i % inputs.size()));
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

    private static final String JWT = "eyJhbGciOiJIUzI1NiJ9.eyJPAYLOAD-_x.SIGNPART-_9";
    private static final String KEY_SECRET = "Ab3".repeat(10) + "Zz";
    private static final String MCP_KEY = "dmk_a1B2c3D4_" + KEY_SECRET;
    private static final String SDK_KEY = "dk_a1B2c3D4_" + KEY_SECRET;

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
                new Shape("https://h.example/a?x=1&key=SECRETVAL", "SECRETVAL"),
                // 4라운드: 이름 + Bearer/Basic + 또 다른 이름
                new Shape("token_type: Bearer\naccess_token: SECRETVAL", "SECRETVAL"),
                new Shape("tokenType: Bearer\n  accessToken: \"SECRETVAL\"", "SECRETVAL"),
                new Shape("token_type=Bearer\naccess_token = SECRETVAL", "SECRETVAL"),
                new Shape("token_type: Bearer access_token: SECRETVAL", "SECRETVAL"),
                new Shape("Invalid token: Bearer token: SECRETVAL", "SECRETVAL"),
                new Shape("credential: Basic password: SECRETVAL", "SECRETVAL"),
                new Shape("Authorization: Bearer\nSECRETVAL", "SECRETVAL"),
                // 4라운드: 이름 없는 Bearer/Basic + 따옴표, 괄호, 특수문자
                new Shape("Illegal header value: Bearer \"SECRETVAL\"", "SECRETVAL"),
                new Shape("Invalid Bearer 'SECRETVAL'", "SECRETVAL"),
                new Shape("Invalid Bearer \\\"SECRETVAL\\\"", "SECRETVAL"),
                new Shape("Invalid Bearer <SECRETVAL>", "SECRETVAL"),
                new Shape("Invalid Bearer [SECRETVAL]", "SECRETVAL"),
                new Shape("Invalid Basic \"SECa x=1 SECb\"", "SECa", "SECb"),
                new Shape("Basic admin:SECRETVAL", "SECRETVAL"),
                new Shape("Basic admin:SECa:SECb", "SECa", "SECb"),
                new Shape("Bearer 12|SECRETVAL", "SECRETVAL"),
                new Shape("Bearer abc%3DSECRETVAL", "SECRETVAL"),
                new Shape("Bearer ab/c+d=SECRETVAL", "SECRETVAL"),
                new Shape("Invalid Bearer token 'SECRETVAL'", "SECRETVAL"),
                new Shape("Invalid Bearer token 'SECa x=1 SECb'", "SECa", "SECb"),
                new Shape("Bearer token SECRETVAL is invalid", "SECRETVAL"),
                new Shape("Bearer token admin:SECRETVAL", "SECRETVAL"),
                new Shape("Bearer: SECRETVAL", "SECRETVAL"),
                new Shape("Bearer=SECRETVAL", "SECRETVAL"),
                new Shape("password=abc Bearer admin:SECRETVAL", "SECRETVAL"),
                // 4라운드: 따옴표 없는 값의 끝
                new Shape("password=SECa SECb SECc", "SECa", "SECb", "SECc"),
                new Shape("password=abc|token: SECRETVAL", "SECRETVAL"),
                new Shape("password=abc|token: \"SECa x=1 SECb\"", "SECa", "SECb"),
                new Shape("(password=abc)(token: SECRETVAL)", "SECRETVAL"),
                new Shape("password=ab],SECRETVAL", "SECRETVAL"),
                new Shape("password=ab/c:SECRETVAL", "SECRETVAL"),
                new Shape("password=mytoken:SECRETVAL", "mytoken", "SECRETVAL"),
                new Shape("password=<SuperSecret>", "SuperSecret"),
                new Shape("password=\"SECa\"SECb", "SECa", "SECb"),
                new Shape("password='SECa''SECb x=1 SECc'", "SECa", "SECb", "SECc"),
                new Shape("password=b'SECa x=1 SECb'", "SECa", "SECb"),
                new Shape("{\\\"password\\\":\\\"SECa\\\\\\\" SECb\\\"}", "SECa", "SECb"),
                new Shape("\"credentials\":{\"user\":\"SECa\",\"value\":\"SECb\"}", "SECa", "SECb"),
                new Shape("\"tokens\":[\"SECa\",\"SECb\"]", "SECa", "SECb"),
                // 4라운드: URL, 이스케이프된 &, 이름 변형, 태그, 옵션, SQL 상세
                new Shape("postgres://root:SEC'RET@db/app", "SEC", "RET"),
                new Shape("postgres://root:SECa&key=abc@db/app", "SECa"),
                new Shape("http://h&password=SECa@SECb", "SECa", "SECb"),
                new Shape("https://h.example/a?x=1&amp;key=SECRETVAL", "SECRETVAL"),
                new Shape("https://h.example/a?x=1\\u0026key=SECRETVAL", "SECRETVAL"),
                new Shape("x\\npass=SECRETVAL", "SECRETVAL"),
                new Shape("MYSQLPASS=SECRETVAL", "SECRETVAL"),
                new Shape("SMTPPASS=SECRETVAL", "SECRETVAL"),
                new Shape("<token type=\"a\">SECa <b>SECb</b></token>", "SECa", "SECb"),
                new Shape("--password \"SECa x=1 SECb\"", "SECa", "SECb"),
                // 4라운드: 이전 버전들과 무작위로 비교해 찾은 것
                new Shape("password=(--token SECRETVAL)", "SECRETVAL"),
                new Shape("pin:--apiKey SECRETVAL x", "SECRETVAL"),
                new Shape("token: --SECRETVAL", "SECRETVAL"),
                new Shape("--token SECRETVAL사유: 거부", "SECRETVAL"),
                new Shape("C:\\token=SECRETVAL", "SECRETVAL"),
                new Shape("응답abc<token>SECRETVAL</token>", "SECRETVAL"),
                new Shape("Authorization=:bearer\nSECRETVAL", "SECRETVAL"),
                new Shape("password=abcBearer\nSECRETVAL", "SECRETVAL"),
                new Shape("응답basic admin:SECRETVAL", "SECRETVAL"),
                new Shape("postgres://root:SEC>RET@db/app", "SEC", "RET"),
                new Shape("msg=\"token\": SECRETVAL", "SECRETVAL"),
                new Shape("password=\"SECa: SECb x=1 SECc\"", "SECa", "SECb", "SECc"),
                new Shape("password='token: SECa x=1 SECb'", "SECa", "SECb"),
                new Shape("password=SECa \"SECb: SECc x=1 SECd\"", "SECa", "SECb", "SECc", "SECd"),
                new Shape("password=\"a\": SECRETVAL", "SECRETVAL"),
                new Shape("X-Bearer: SECRETVAL", "SECRETVAL"),
                new Shape("Authorization: x, password:\nSECRETVAL", "SECRETVAL"),
                new Shape("Authorization: Digest \"token\":\"a\", response=\"SECRETVAL\"", "SECRETVAL"),
                new Shape("token: abc, \"Bearer \"SECa x=1 SECb\"", "SECa", "SECb"),
                new Shape("password=\"SECa\"SECb x=1 SECc\"", "SECa", "SECb", "SECc"),
                new Shape("token: a, \"Bearer \"apiKey\" = SECRETVAL", "SECRETVAL"),
                new Shape("password: \\\"\\\"\\\"SECRETVAL", "SECRETVAL"),
                new Shape("authorizationCode=SECRETVAL", "SECRETVAL"),
                new Shape("Key (api_key)=(SECRETVAL) already exists.", "SECRETVAL"),
                // 최종 리뷰: 띄어 쓴 이름과 한글 이름
                new Shape("API key: SECRETVAL", "SECRETVAL"),
                new Shape("secret key: SECRETVAL", "SECRETVAL"),
                new Shape("access key: SECRETVAL", "SECRETVAL"),
                new Shape("private key: SECRETVAL", "SECRETVAL"),
                new Shape("service key: SECRETVAL", "SECRETVAL"),
                new Shape("비밀번호: SECRETVAL", "SECRETVAL"),
                new Shape("패스워드: SECRETVAL", "SECRETVAL"),
                new Shape("암호: SECRETVAL", "SECRETVAL"),
                new Shape("토큰: SECRETVAL", "SECRETVAL"),
                new Shape("인증키: SECRETVAL", "SECRETVAL"),
                new Shape("인증 키: SECRETVAL", "SECRETVAL"),
                new Shape("비밀키: SECRETVAL", "SECRETVAL"),
                new Shape("비밀 키: SECRETVAL", "SECRETVAL"),
                new Shape("api 키: SECRETVAL", "SECRETVAL"),
                new Shape("서비스키: SECRETVAL", "SECRETVAL"),
                new Shape("서비스 키: SECRETVAL", "SECRETVAL"),
                new Shape("시크릿: SECRETVAL", "SECRETVAL"),
                new Shape("Invalid API  KEY = SECRETVAL", "SECRETVAL"),
                new Shape("myApi key=SECRETVAL", "SECRETVAL"),
                new Shape("API 키: SECRETVAL", "SECRETVAL"),
                new Shape("새비밀번호 : SECRETVAL", "SECRETVAL"),
                new Shape("비밀번호: SECa SECb, SECc x=1 SECd", "SECa", "SECb", "SECc", "SECd"),
                new Shape("{\"비밀번호\":\"SECa SECb\"}", "SECa", "SECb"),
                new Shape("{\\\"토큰\\\":\\\"SECRETVAL\\\"}", "SECRETVAL"),
                new Shape("Key (API key)=(SECRETVAL)", "SECRETVAL"),
                new Shape("토큰 => SECRETVAL", "SECRETVAL"),
                // 앞 비밀을 가리는 구간이 이름의 첫 낱말을 삼킨 경우
                new Shape("password=abc API key: SECRETVAL", "SECRETVAL"),
                new Shape("Bearer abc 인증 키: SECRETVAL", "SECRETVAL"),
                // 최종 리뷰: 이름 없이 모양으로 알아보는 비밀
                new Shape("JWT 거부 " + JWT, "eyJ", "PAYLOAD", "SIGNPART"),
                new Shape("InvalidTokenException: Invalid token " + JWT, "eyJ", "PAYLOAD", "SIGNPART"),
                new Shape("세션_" + JWT + ".", "eyJ", "PAYLOAD", "SIGNPART"),
                new Shape("session_" + JWT, "eyJ", "PAYLOAD", "SIGNPART"),
                new Shape("https://h.example/cb?code%3D" + JWT + "&x=1", "eyJ", "PAYLOAD", "SIGNPART"),
                new Shape("키 " + MCP_KEY + " 거부", KEY_SECRET),
                new Shape("mcp:" + MCP_KEY, KEY_SECRET),
                new Shape("[" + SDK_KEY + "]", KEY_SECRET),
                new Shape("x_" + SDK_KEY + "9", KEY_SECRET));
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

    @Test
    @DisplayName("비밀처럼 보이는 낱말이 있어도 일반 오류는 그대로 읽힌다")
    void ordinaryTextWithSecretLikeWordsUnchanged() {
        for (String text : List.of(
                "monkey=banana", "compass=north", "bypass: true", "passed=10 failed=2", "pass=10 fail=2",
                "Invalid method signature: run(String)", "key=value in plain text",
                "ERROR: null value in column \"token\" violates not-null constraint",
                "ERROR: column \"api_key\" of relation \"member\" does not exist",
                "duplicate key value violates unique constraint \"uk_key\"",
                "duplicate key: 5", "primary key: 5", "foreign key: x", "암호화: 실패",
                "비밀번호가 틀렸습니다", "토큰 만료 시각이 지났습니다", "비밀번호\n사유: 시간 초과",
                "API key is missing", "private keyboard: x", "키: 5", "인증 실패: 만료",
                "키 dmk_a1B2c3D4 만료", "키 dmk_a1B2c3D4… 만료", "SDK 키 dk_a1B2c3D4_ 폐기",
                "constraint uk_sdk_customer_client_id", "eyJ 로 시작하지 않는 토큰입니다",
                "\tat com.daram.auth.TokenService.verify(TokenService.java:42)")) {
            assertThat(ErrorTextSanitizer.sanitize(text)).as(text).isEqualTo(text);
        }
    }

    @Test
    @DisplayName("비밀 뒤에 오는 일반 항목(상태, 단계, 호스트)은 남는다")
    void fieldsAfterSecretStayReadable() {
        assertThat(ErrorTextSanitizer.sanitize("preauthorization: pending step=3 rows=10")).endsWith("step=3 rows=10");
        assertThat(ErrorTextSanitizer.sanitize("password=a b c status=500 사유: 시간 초과"))
                .isEqualTo("password=******** status=500 사유: 시간 초과");
        assertThat(ErrorTextSanitizer.sanitize("GET https://h.example/a?token=abc&page=2"))
                .isEqualTo("GET https://h.example/a?token=********&page=2");
        assertThat(ErrorTextSanitizer.sanitize("token: abc\nConnection refused: db:5432"))
                .isEqualTo("token: ********\nConnection refused: db:5432");
        assertThat(ErrorTextSanitizer.sanitize("{\"msg\":\"Invalid Bearer abc\",\"pin\":1234,\"status\":500}"))
                .isEqualTo("{\"msg\":\"Invalid Bearer ********\",\"pin\":\"********\",\"status\":500}");
        assertThat(ErrorTextSanitizer.sanitize("--password abc --host db1")).isEqualTo("--password ******** --host db1");
        assertThat(ErrorTextSanitizer.sanitize("https://x-access-token:SECRETVAL@git.example/repo"))
                .isEqualTo("https://********@git.example/repo");
    }

    @Test
    @DisplayName("예외 클래스 이름에 token 등이 들어 있어도 설명 문장은 읽힌다")
    void exceptionMessagesStayReadable() {
        for (String prefix : List.of("", "Caused by: ", "org.springframework.security.authentication.",
                "Caused by: org.springframework.security.authentication.")) {
            for (String text : List.of(
                    "InvalidTokenException: JWT expired at 2026-12-18T00:00:00Z",
                    "BadCredentialsException: Bad credentials",
                    "SignatureException: JWT signature does not match locally computed signature",
                    "ClientAuthorizationException: [invalid_grant] Refresh token expired",
                    "AuthorizationDeniedException: Access Denied",
                    "InvalidTokenError: token expired")) {
                assertThat(ErrorTextSanitizer.sanitize(prefix + text)).isEqualTo(prefix + text);
            }
            assertThat(ErrorTextSanitizer.sanitize(prefix
                    + "SQLInvalidAuthorizationSpecException: Access denied for user 'app'@'db' (using password: YES)"))
                    .startsWith(prefix + "SQLInvalidAuthorizationSpecException: Access denied for user 'app'@'db' (using password: ");
        }
    }

    @Test
    @DisplayName("예외 메시지가 비밀로 시작하거나 이름 붙은 비밀을 담으면 가린다")
    void secretsInExceptionMessagesAreMasked() {
        for (String prefix : List.of("", "Caused by: ", "org.springframework.security.authentication.")) {
            for (String text : List.of(
                    "InvalidTokenException: SECRETVAL",
                    "InvalidTokenException: SECRETVAL\n\tat com.daram.A.b(A.java:3)",
                    "InvalidTokenException: eyJ0.SECRETVAL is expired",
                    "InvalidTokenException: Bearer SECRETVAL",
                    "InvalidTokenException: Bearer SECRETVAL is expired",
                    "InvalidTokenException: token=SECRETVAL rejected",
                    "InvalidTokenException: JWT rejected, token=SECRETVAL",
                    "BadCredentialsException: password: SECRETVAL",
                    "InvalidTokenException: \"SECRETVAL\"",
                    "InvalidTokenException: [SECRETVAL] is expired",
                    "lastTokenError=SECRETVAL is set",
                    "tokenError: SECRETVAL is set")) {
                assertMasked(prefix + text, "SECRETVAL");
            }
        }
    }

    @Test
    @DisplayName("띄어 쓴 이름과 한글 이름은 그 줄 끝까지만 가린다")
    void spelledLabelsMaskToEndOfLine() {
        assertThat(ErrorTextSanitizer.sanitize("인증 실패 비밀번호: a b, c=1\n사유: 시간 초과"))
                .isEqualTo("인증 실패 비밀번호: ********\n사유: 시간 초과");
        assertThat(ErrorTextSanitizer.sanitize("Invalid API key: abc def\r\nstatus=500"))
                .isEqualTo("Invalid API key: ********\r\nstatus=500");
        assertThat(ErrorTextSanitizer.sanitize("비밀번호:\n사유: 시간 초과")).isEqualTo("비밀번호:\n사유: 시간 초과");
    }

    @Test
    @DisplayName("JWT와 플랫폼 키는 그 값만 가리고 앞뒤 글은 남긴다")
    void bareSecretsAreMaskedInPlace() {
        assertThat(ErrorTextSanitizer.sanitize("호출 " + JWT + " 거부")).isEqualTo("호출 ******** 거부");
        assertThat(ErrorTextSanitizer.sanitize("호출 " + MCP_KEY + ", " + SDK_KEY + " 거부"))
                .isEqualTo("호출 ********, ******** 거부");
    }

    @Test
    @DisplayName("긴 덩어리 안의 JWT를 가려도, 생략되던 뒷부분이 드러나지 않는다")
    void maskingInLongRunDoesNotRevealTail() {
        String longJwt = "eyJhbGciOiJIUzI1NiJ9." + "p".repeat(200) + ".sig";
        String out = ErrorTextSanitizer.sanitize("GET https://h.example/a?x=1&t=" + longJwt + "&note=TAILVALUE 실패");
        assertThat(out).contains("h.example/a", "[긴 문자열 생략]", "실패").doesNotContain("TAILVALUE", "eyJ", "ppp");
    }

    @Test
    @DisplayName("JSON 안의 한글 이름을 가려도, 필드 이름으로 가리던 다른 값이 드러나지 않는다")
    void maskingInJsonKeepsFieldNameMasking() {
        assertMasked("{\"userssn\":\"SECa\",\"비밀번호\":\"SECb\"}", "SECa", "SECb");
        // JSON 을 다시 쓰면서 긴 값이 짧아져도, 함께 생략되던 이웃 값이 나타나지 않는다
        assertMasked("{\"shipping\":\"eyJhbGci." + "p".repeat(200) + ".sig\",\"a\":\"TAILVALUE\"}", "TAILVALUE", "ppp");
    }

    // ---- 무작위 조합 ----

    /** "ZQ"로 시작하는 비밀. 절반은 자격 증명에 흔한 특수문자로 이어 붙인 두 조각이다. */
    private static String randomSecret(Random random) {
        String secret = "ZQ" + Long.toString(random.nextLong() & Long.MAX_VALUE, 36).toUpperCase();
        if (random.nextBoolean()) {
            return secret;
        }
        return secret + ":|%/+=".charAt(random.nextInt(6)) + "ZQ" + random.nextInt(1_000_000);
    }

    /**
     * 고정 시드로 조각(이름, 구분자, 따옴표, Bearer/Basic, 쉼표, 중괄호, 채움말)을 이어 붙여도
     * 이름이 붙은 공백 없는 비밀이 결과에 남지 않는지 본다. 비밀은 모두 "ZQ"로 시작하고 채움말에는 "ZQ"가 없다.
     * 제외하는 알려진 한계: 이름 없는 비밀, 값 안의 공백이나 쉼표 뒤에 이름=이 들어간 따옴표 없는 값.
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
                String secret = randomSecret(random);
                String q = quotes[random.nextInt(quotes.length)];
                if (!q.isEmpty() && random.nextInt(3) == 0) {
                    // 따옴표 안에는 공백과 이름 모양이 있어도 된다
                    secret = secret + (random.nextBoolean() ? ": " : " x=1 ") + randomSecret(random);
                }
                if (random.nextInt(5) == 0) {
                    // 이름 없이 Bearer/Basic 뒤에 바로 오는 자격 증명
                    sb.append(random.nextBoolean() ? "Invalid Bearer " : "Basic ").append(q).append(secret).append(q);
                    continue;
                }
                if (random.nextInt(5) == 0) {
                    // 이름 + Bearer/Basic + 또 다른 이름
                    sb.append(labels[random.nextInt(labels.length)]).append(separators[random.nextInt(separators.length)])
                            .append(random.nextBoolean() ? "Bearer" : "Basic").append(random.nextBoolean() ? " " : "\n");
                }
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
