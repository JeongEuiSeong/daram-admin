package com.daram.admin.management.service;

import com.daram.admin.common.util.MaskingUtil;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 오류 메시지를 MCP 응답에 내보내기 전에 가리고 자른다. 순서: 제한 → 우리 규칙 → 긴 덩어리 줄이기 → maskAll → 자르기.
 * <ul>
 *   <li>원문은 4,000자로 제한하고, 잘린 끝의 미완성 토큰은 버린다(반쪽짜리 비밀이 남지 않게).</li>
 *   <li>우리 규칙은 이름이 보이는 원문에 먼저 적용한다(긴 덩어리를 먼저 줄이면 이름이 사라져 값이 남는다).
 *       정규식은 모두 선형이다(소유적 수량자, 시작 위치 제한, 이름 판단은 매치 뒤 코드에서).</li>
 *   <li>공백 없이 200자를 넘는 덩어리는 maskAll(이메일 정규식이 긴 덩어리에서 제곱 시간) 전에
 *       앞 150자 안의 마지막 구분자까지만 남기고 생략 표시를 붙인다. 구분자 뒤는 통째로 버리므로
 *       구분자를 넘나드는 이메일·토큰 조각이 남지 않는다.</li>
 * </ul>
 * 알려진 한계: 따옴표 없는 값에 공백이 들어 있으면(예: {@code password=abc def}) 첫 단어만 가려진다.
 * 이름 없는 비밀(키 라벨 없는 임의 문자열)은 가릴 수 없다.
 */
public final class ErrorTextSanitizer {

    static final int ERROR_MAX_LEN = 500;
    static final int RAW_MAX_LEN = 4_000;
    static final int MAX_RUN_LEN = 200;
    static final int RUN_HEAD_LEN = 150;
    private static final String MASK = "********";
    private static final String OMITTED = "[긴 문자열 생략]";

    /**
     * ://user:password@host 의 사용자 정보. 스킴 앞 글자(숫자, ANSI 색 코드 등)와 무관하게 "://" 에서 시작하므로
     * 시작 위치가 "://" 출현마다 한 번뿐이고, 사용자 정보는 / ? # 공백 따옴표 앞에서 끝나 선형이다.
     */
    private static final Pattern URL_USERINFO = Pattern.compile("(://)[^\\s/?#\"'<>\\\\]*@");

    /**
     * Bearer/Basic 자격 증명(헤더 이름 없이 나온 경우). 자격 증명은 토큰 글자로만 이루어져 따옴표, 쉼표, 중괄호에서 멈춘다.
     * 바로 뒤에 [=:] 가 오면 그 단어는 값이 아니라 이름이다("Bearer token: X"): 비밀 이름이면 건드리지 않고 이름 규칙에 맡긴다.
     */
    private static final Pattern SCHEME_CREDENTIAL = Pattern.compile(
            "(?i)(?<!\\w)(bearer|basic)\\s++([A-Za-z0-9._~+/\\-]++)(=*)(\\s*+[=:])?");

    /** Authorization 계열 헤더(X-Authorization, Proxy-Authorization 포함)는 이름 뒤 줄 끝까지(스킴과 값이 여럿일 수 있다). */
    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)(authorization(?:\\\\?[\"'])?\\s*+[=:]\\s*+)[^\\r\\n]*+");

    private static final Pattern XML_ELEMENT = Pattern.compile("<([\\w.-]++)>([^<]*+)</\\1>");

    /** --password 값 (공백으로 구분된 명령행 옵션). */
    private static final Pattern CLI_OPTION = Pattern.compile("(?<![\\w.-])(--[\\w-]++)(\\s++)(?!-)(\\S++)");

    /** 이름 + 구분자. 이름이 비밀인지는 매치 뒤에 코드로 판단한다. 따옴표와 이스케이프된 따옴표(\")를 허용한다. */
    private static final Pattern NAME_SEPARATOR = Pattern.compile(
            "(?<![\\w.-])(?:\\\\?[\"'])?([\\w.-]++)(?:\\\\?[\"'])?\\s*+[=:]\\s*+");

    /**
     * 따옴표 없는 값: 공백 전까지. 단, 다음 이름이 시작되는 곳(쉼표/세미콜론/& 뒤에 이름과 구분자가 오는 곳)과
     * JSON 을 닫는 }, ] 앞에서는 멈춘다 — 그래야 뒤따르는 비밀의 이름이 값에 먹히지 않는다.
     * password=abc,def 처럼 쉼표 뒤에 이름 구분자가 없으면 값의 일부로 보고 전부 가린다.
     */
    private static final String UNQUOTED =
            "(?:(?![,;&]\\s*+(?:\\\\?[\"'])?[\\w.-]++(?:\\\\?[\"'])?\\s*+[=:])"
                    + "(?![}\\]](?:[\\s,}\\]\"']|\\z))\\S)++";

    /**
     * 구분자 뒤의 값: 이스케이프된 JSON 문자열(\"), 큰따옴표, 작은따옴표(백슬래시 이스케이프 허용), 공백 전까지.
     * 따옴표를 열고 닫지 않으면 글 끝까지가 값이다(\z).
     */
    private static final Pattern VALUE = Pattern.compile(
            "\\\\\"(?:(?!\\\\\")[\\s\\S])*+(?:\\\\\"|\\z)"
                    + "|\"(?:[^\"\\\\]|\\\\[\\s\\S])*+(?:\"|\\z)"
                    + "|'(?:[^'\\\\]|\\\\[\\s\\S])*+(?:'|\\z)"
                    + "|" + UNQUOTED);

    private static final Pattern NAME_PARTS = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|[_.\\-]+");

    private static final Pattern SEPARATORS = Pattern.compile("[_.\\-]+");

    /** 이름 어디에 들어 있어도 비밀로 보는 낱말(PGPASSWORD, dbpassword, authtoken, password1 ...). 소문자, 구분자 제거 기준. */
    private static final List<String> SECRET_SUBSTRINGS = List.of(
            "password", "passwd", "pwd", "passphrase", "secret", "token", "credential",
            "apikey", "accesskey", "privatekey", "servicekey", "signingkey", "encryptionkey",
            "securitycode", "accountnumber", "accountno", "pincode", "authkey", "signature");
    /** 짧아서 다른 낱말에 섞이기 쉬운 이름은 단어 단위로만 본다(errno 속 rrn, monkey 속 key 를 건드리지 않는다). */
    private static final Set<String> SECRET_PARTS = Set.of("cvv", "cvc", "ssn", "rrn", "jumin", "pin",
            "pass", "dbpass", "userpass", "mypass", "pgpass");
    private static final Pattern TRAILING_DIGITS = Pattern.compile("\\d+$");

    private ErrorTextSanitizer() {
    }

    public static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String text = bound(raw);
        text = URL_USERINFO.matcher(text).replaceAll("$1" + MASK + "@");
        text = AUTH_HEADER.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + MASK));
        text = maskSchemeCredentials(text);
        text = maskXmlElements(text);
        text = maskCliOptions(text);
        text = maskNamedValues(text);
        text = MaskingUtil.maskAll(shortenLongRuns(text));
        return cut(text);
    }

    /** 공백 없는 200자 초과 덩어리를, 앞 150자 안의 마지막 구분자 앞까지 + 생략 표시로 바꾼다. 선형. */
    private static String shortenLongRuns(String text) {
        StringBuilder out = null;
        int copied = 0;
        int i = 0;
        int n = text.length();
        while (i < n) {
            if (Character.isWhitespace(text.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            while (i < n && !Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (i - start > MAX_RUN_LEN) {
                if (out == null) {
                    out = new StringBuilder(n);
                }
                out.append(text, copied, start).append(text, start, start + headLength(text, start)).append(OMITTED);
                copied = i;
            }
        }
        return out == null ? text : out.append(text, copied, n).toString();
    }

    /** run[0, RUN_HEAD_LEN] 안의 마지막 구분자 위치(그 문자는 제외). 없으면 0. */
    private static int headLength(String text, int start) {
        for (int k = RUN_HEAD_LEN; k > 0; k--) {
            if (isDelimiter(text.charAt(start + k))) {
                return k;
            }
        }
        return 0;
    }

    /** 이메일·토큰·숫자 서식에 쓰이는 글자(영숫자 . _ + - @)가 아닌 문장부호. */
    private static boolean isDelimiter(char c) {
        return "/?&=,;:()[]{}<>\"'\\|#%~!*^`$".indexOf(c) >= 0;
    }

    /** 4,000자로 제한. 잘렸다면 끝의 공백 없는 미완성 덩어리도 버린다. */
    private static String bound(String raw) {
        if (raw.length() <= RAW_MAX_LEN) {
            return raw;
        }
        int end = RAW_MAX_LEN;
        while (end > 0 && !Character.isWhitespace(raw.charAt(end - 1))) {
            end--;
        }
        return raw.substring(0, end);
    }

    private static String cut(String text) {
        if (text.length() <= ERROR_MAX_LEN) {
            return text;
        }
        int end = ERROR_MAX_LEN;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private static String maskSchemeCredentials(String text) {
        return SCHEME_CREDENTIAL.matcher(text).replaceAll(m -> {
            // 뒤따르는 = 는 base64 패딩일 수도, "credential=값" 의 구분자일 수도 있다. 비밀 이름이면 구분자로 보고 이름 규칙에 맡긴다.
            boolean labelFollows = !m.group(3).isEmpty() || m.group(4) != null;
            if (labelFollows && isSecretName(m.group(2))) {
                return Matcher.quoteReplacement(m.group());
            }
            return Matcher.quoteReplacement(m.group(1) + " " + MASK + (m.group(4) != null ? m.group(4) : ""));
        });
    }

    private static String maskXmlElements(String text) {
        return XML_ELEMENT.matcher(text).replaceAll(m -> Matcher.quoteReplacement(isSecretName(m.group(1))
                ? "<" + m.group(1) + ">" + MASK + "</" + m.group(1) + ">" : m.group()));
    }

    private static String maskCliOptions(String text) {
        return CLI_OPTION.matcher(text).replaceAll(m -> Matcher.quoteReplacement(isSecretName(m.group(1))
                ? m.group(1) + m.group(2) + MASK : m.group()));
    }

    /** name=값 / name: 값 (JSON, 파이썬 딕셔너리 포함). 비밀 이름이 아니면 값 안쪽도 계속 살핀다. */
    private static String maskNamedValues(String text) {
        Matcher name = NAME_SEPARATOR.matcher(text);
        Matcher value = VALUE.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int copied = 0;
        int pos = 0;
        while (pos < text.length() && name.find(pos)) {
            pos = name.end();
            if (!isSecretName(name.group(1)) && !isUrlKeyParameter(text, name.start(1), name.group(1))) {
                continue;
            }
            value.region(name.end(), text.length());
            if (value.lookingAt()) {
                int end = value.end();
                int maskFrom = name.end();
                String masked = maskedValue(value.group());
                // "token=Bearer X", "sig= Basic 'X'": 스킴 낱말 뒤의 실제 값까지 가린다(스킴은 그대로 둔다).
                if (value.group().equalsIgnoreCase("bearer") || value.group().equalsIgnoreCase("basic")) {
                    int k = end;
                    while (k < text.length() && Character.isWhitespace(text.charAt(k))) {
                        k++;
                    }
                    if (k > end) {
                        value.region(k, text.length());
                        if (value.lookingAt()) {
                            out.append(text, copied, k);
                            masked = maskedValue(value.group());
                            end = value.end();
                            maskFrom = -1;
                        }
                    }
                }
                if (maskFrom >= 0) {
                    out.append(text, copied, maskFrom);
                }
                out.append(masked);
                copied = end;
                pos = end;
            }
        }
        return out.append(text, copied, text.length()).toString();
    }

    /** 이름 그대로 key 인 URL 쿼리 매개변수(?key= / &key=). 일반 문장 속 key= 는 비밀로 보지 않는다. */
    private static boolean isUrlKeyParameter(String text, int nameStart, String name) {
        return name.equalsIgnoreCase("key") && nameStart > 0 && "?&".indexOf(text.charAt(nameStart - 1)) >= 0;
    }

    /** 값을 MASK 로 바꾸되 값을 감싼 따옴표는 그대로 둔다(JSON 이 유효하게 남는다). 닫는 따옴표가 없으면 열기만 남긴다. */
    private static String maskedValue(String value) {
        String quote = value.startsWith("\\\"") ? "\\\"" : value.startsWith("\"") ? "\"" : value.startsWith("'") ? "'" : "";
        if (quote.isEmpty()) {
            return MASK;
        }
        boolean closed = value.length() >= 2 * quote.length() && value.endsWith(quote);
        return quote + MASK + (closed ? quote : "");
    }

    /**
     * 비밀 이름 판단. 긴 낱말(password, token, secret ...)은 이름 어디에 있어도 비밀이고,
     * 짧은 낱말(ssn, pin ...)은 이름을 snake/kebab/camelCase 로 쪼갠 단어와 같을 때만 비밀이다.
     * monkey=banana 처럼 key 만 들어 있는 이름은 비밀이 아니다.
     */
    private static boolean isSecretName(String name) {
        String squashed = SEPARATORS.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
        for (String word : SECRET_SUBSTRINGS) {
            if (squashed.contains(word)) {
                return true;
            }
        }
        for (String part : NAME_PARTS.split(name)) {
            if (SECRET_PARTS.contains(TRAILING_DIGITS.matcher(part.toLowerCase(Locale.ROOT)).replaceAll(""))) {
                return true;
            }
        }
        return false;
    }
}
