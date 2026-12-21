package com.daram.admin.management.service;

import com.daram.admin.common.util.MaskingUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 오류 메시지를 MCP 응답에 내보내기 전에 가리고 자른다. 순서: 제한 → 한 번 훑으며 가리기 → 표기로 가리기 → 긴 덩어리 줄이기 → maskAll → 자르기.
 * <ul>
 *   <li>원문은 4,000자로 제한하고, 잘린 끝의 미완성 토큰은 버린다(반쪽짜리 비밀이 남지 않게).</li>
 *   <li>가리기는 왼쪽에서 오른쪽으로 한 번만 훑는다({@link Scan}). 규칙 여러 개를 차례로 돌리면 앞 규칙이 뒤 규칙에 필요한
 *       이름을 지워 값이 남기 때문이다. 비밀의 이름(이름 + : 또는 =, --옵션, &lt;태그&gt;)이나 Bearer/Basic 을 만나면 값을 가린다.
 *       <ul>
 *         <li>따옴표로 시작하면 닫는 따옴표까지(없으면 글 끝까지), 괄호로 시작하면 짝이 맞는 괄호까지.</li>
 *         <li>그 밖에는 공백이나 , ; &amp; 뒤에서 시작하는 다음 이름 또는 줄 끝까지. 애매하면 더 가린다:
 *             같은 줄에서 비밀 뒤에 오는 평범한 낱말도 가려진다.</li>
 *         <li>가리는 구간 안에서 비밀의 이름을 만나면 그 값도 반드시 살핀다.</li>
 *       </ul></li>
 *   <li>훑은 결과에서 남은 두 가지를 표기로 찾아 더 가린다({@link #maskSpelledSecrets}).
 *       띄어 쓴 이름({@code API key:})과 한글 이름({@code 비밀번호:})은 : 나 = 뒤부터 줄 끝까지,
 *       JWT 와 플랫폼 키(dmk_, dk_)는 이름이 없어도 그 값만.</li>
 *   <li>공백 없이 200자를 넘는 덩어리는 maskAll(이메일 정규식이 긴 덩어리에서 제곱 시간) 전에
 *       앞 150자 안의 마지막 구분자까지만 남기고 생략 표시를 붙인다. 구분자 뒤는 통째로 버리므로
 *       구분자를 넘나드는 이메일·토큰 조각이 남지 않는다.</li>
 * </ul>
 * 알려진 한계(가리지 못하는 것):
 * <ul>
 *   <li>이름도 Bearer/Basic 도 없고 JWT·플랫폼 키 모양도 아닌 비밀(예: 두 토막뿐인 JWT, 뒤가 잘린 dmk_ 키).</li>
 *   <li>목록에 없는 이름이 붙은 비밀(세션 쿠키, {@code auth key:}, {@code 개인 키:} 등)과,
 *       이름 바로 뒤에 : 나 = 가 없는 비밀(예: {@code 비밀번호는 abcd}).</li>
 *   <li>따옴표 없는 값 안에서 공백이나 , ; &amp; 뒤에 이름 모양이 나올 때 그 뒤쪽(예: {@code password=ab cd:ef} 의 ef).
 *       한글 이름이 다른 비밀의 값 첫머리로 함께 가려질 때도 같다(예: {@code InvalidTokenException: 비밀번호: ab:cd}).</li>
 *   <li>따옴표 없는 값이 여러 줄일 때 둘째 줄부터(예: PEM 개인 키 본문). 띄어 쓴 이름과 한글 이름은 따옴표가 있어도 그 줄까지만 가린다.</li>
 *   <li>따옴표나 태그로 닫힌 값 뒤에 이름 없이 이어지는 비밀(예: {@code password="a", SECRET}).</li>
 *   <li>성공 건수(pass=10 fail=2)나 메서드 모양(signature: run(String))으로 적힌 값.</li>
 *   <li>비밀 낱말이 든 예외 이름 뒤의 설명 문장에 이름 없이 든 비밀. 첫 낱말이 글자만으로 되어 있고 뒤에 글이 이어지면
 *       설명으로 본다(예: {@code InvalidTokenException: abcdef is expired} 의 abcdef).</li>
 *   <li>따옴표나 구분자 자체가 인코딩된 표기(%3D, &amp;quot;, {@literal \}u003d).</li>
 *   <li>사용자 정보 안에 / ? # 큰따옴표, 백슬래시가 그대로 든 URL.</li>
 * </ul>
 */
public final class ErrorTextSanitizer {

    static final int ERROR_MAX_LEN = 500;
    static final int RAW_MAX_LEN = 4_000;
    static final int MAX_RUN_LEN = 200;
    static final int RUN_HEAD_LEN = 150;
    private static final String MASK = "********";
    private static final String OMITTED = "[긴 문자열 생략]";

    /**
     * ://user:password@ 의 사용자 정보. / ? # 공백 큰따옴표 앞에서 끝나므로 선형이다.
     * 작은따옴표는 비밀번호 글자일 수 있어 허용하되, 뒤에 구분자가 오면 URL 을 닫는 따옴표로 본다.
     */
    private static final Pattern URL_USERINFO = Pattern.compile(
            "://(?:(?:[^\\s/?#\"'\\\\@]|'(?![\\s,;:)}\\]]|\\z))*+@)++");

    /** 여는 태그. 이름 뒤 속성은 2번 그룹. */
    private static final Pattern OPEN_TAG = Pattern.compile("<([\\w.:-]++)(\\s[^<>]*+)?>");

    /** 따옴표 붙은 이름 뒤의 JSON 숫자·불리언·null. 구조를 닫는 } 나 다음 항목 앞에서만 인정한다. */
    private static final Pattern JSON_LITERAL = Pattern.compile(
            "(?:-?\\d[\\d.eE+-]*+|true|false|null)(?=\\s*+(?:}|,\\s*+\\\\*+[\"']|\\z))");

    /** 가리는 구간을 끝내는 평범한 이름(한글 포함). 12:30 같은 시각은 이름이 아니므로 글자로 시작해야 한다. */
    private static final Pattern ANY_LABEL = Pattern.compile(
            "(?:(\\\\*+[\"'])[\\p{L}_][\\p{L}\\d_.-]*+\\1|[\\p{L}_][\\p{L}\\d_.-]*+(?:\\\\*+[\"'])?)\\s*+[=:]|--[A-Za-z]");

    /** "pass=10 fail=2" 처럼 건수를 적은 pass. */
    private static final Pattern PASS_COUNT = Pattern.compile(
            "\\s*+\\d{1,9}[\\s,;/]++(?:fail|skip|error|warn|total)\\w*+\\s*+[=:]", Pattern.CASE_INSENSITIVE);

    /** "method signature: run(String)" 의 메서드 모양. */
    private static final Pattern METHOD_SHAPE = Pattern.compile(
            "\\s*+[A-Za-z_$][\\w.$]*+\\([\\w.$<>\\[\\], ]*+\\)");

    /** "(TokenService.java:42)" 의 줄 번호. */
    private static final Pattern LINE_NUMBER = Pattern.compile("\\d++\\)");

    /** 예외 클래스 이름(패키지 포함 가능): InvalidTokenException, a.b.BadCredentialsException ... */
    private static final Pattern EXCEPTION_NAME = Pattern.compile("(?:[\\w-]++\\.)*+[A-Z]\\w*(?:Exception|Error)");

    /** "예외이름: 설명 문장"의 설명: 글자만으로 된 낱말이나 [소문자_코드]로 시작하고 같은 줄에 글이 더 이어진다. */
    private static final Pattern EXCEPTION_MESSAGE = Pattern.compile(
            "[ \\t]*+(?!(?i:bearer|basic)\\b)(?:[A-Za-z]++|\\[[a-z_]++])[ \\t]++\\S");

    /** 백슬래시 바로 뒤에서 시작한 이름에 섞여 들어온 이스케이프 글자({@literal \}n, {@literal \}u0026 ...). */
    private static final Pattern ESCAPE_LETTERS = Pattern.compile("^(?:u[0-9a-fA-F]{4}|[nrt])");

    private static final Pattern NAME_PARTS = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|[_.\\-]+");

    private static final Pattern SEPARATORS = Pattern.compile("[_.\\-]+");

    /** 이름 어디에 들어 있어도 비밀로 보는 낱말(PGPASSWORD, dbpassword, authtoken, password1 ...). 소문자, 구분자 제거 기준. */
    private static final List<String> SECRET_SUBSTRINGS = List.of(
            "password", "passwd", "pwd", "passphrase", "secret", "token", "credential",
            "apikey", "accesskey", "privatekey", "servicekey", "signingkey", "encryptionkey",
            "securitycode", "accountnumber", "accountno", "pincode", "authkey", "signature", "authorization");
    /** 짧아서 다른 낱말에 섞이기 쉬운 이름은 단어 단위로만 본다(errno 속 rrn, monkey 속 key 를 건드리지 않는다). */
    private static final Set<String> SECRET_PARTS = Set.of("cvv", "cvc", "ssn", "rrn", "jumin", "pin");
    /** pass 로 끝나는 낱말(DBPASS, SMTPPASS ...)은 비밀로 보되, 다음으로 끝나는 일반 낱말은 뺀다. */
    private static final List<String> ORDINARY_PASS_WORDS = List.of(
            "bypass", "compass", "encompass", "trespass", "surpass", "overpass", "underpass");
    /** Bearer/Basic 과 실제 값 사이에 끼는 설명 낱말("Bearer token abc"). */
    private static final Set<String> FILLER_WORDS = Set.of("token", "tokens", "credential", "credentials",
            "value", "header", "auth", "authentication");
    private static final Pattern TRAILING_DIGITS = Pattern.compile("\\d+$");

    /**
     * 띄어 쓴 이름과 한글 이름 + : 또는 =. 1번 그룹은 줄 끝까지의 값.
     * "password=abc API key: x" 는 훑으면서 API 까지 가려 "******** key: x" 가 되므로, 가린 자리 뒤의 key 와 키도 이름으로 본다.
     */
    private static final Pattern SPELLED_LABEL = Pattern.compile(
            "(?:(?:api|secret|access|private|service|\\*{8})\\h++key"
                    + "|(?:비밀|인증|서비스)\\h*+키|(?:api|\\*{8})\\h++키"
                    + "|비밀번호|패스워드|암호|토큰|시크릿)"
                    + "(?:\\\\*+[\"'])?+[)\\]]?+\\h*+[:=]([^\\r\\n]*+)", Pattern.CASE_INSENSITIVE);

    /** JWT(점으로 이은 base64url 세 토막 이상). 앞에 글자가 붙어 있어도(session_eyJ..) eyJ 부터 1번 그룹이다. */
    private static final Pattern JWT = Pattern.compile(
            "(?<![\\w-])(?>[\\w-]*?(?=eyJ))(eyJ[\\w-]++(?:\\.[\\w-]*+){2,}+)");

    /** MCP 키와 SDK 키의 원문. 화면에 보이는 앞부분(dmk_ + 8자)만으로는 맞지 않는다. */
    private static final Pattern PLATFORM_KEY = Pattern.compile("((?:dmk|dk)_[A-Za-z0-9]{8}_[A-Za-z0-9]{32,}+)");

    /** 가릴 글자를 잠시 대신하는 글자(사용자 정의 영역). 길이와 공백을 지켜 긴 덩어리 판단이 달라지지 않게 한다. */
    private static final char HIDDEN = '\uE000';
    private static final Pattern HIDDEN_VALUE = Pattern.compile(HIDDEN + "++(?:\\h++" + HIDDEN + "++)*+");

    private static final ObjectMapper JSON = new ObjectMapper();

    private ErrorTextSanitizer() {
    }

    public static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String text = new Scan(bound(raw)).run();
        text = HIDDEN_VALUE.matcher(shortenLongRuns(maskSpelledSecrets(text))).replaceAll(MASK);
        return cut(MaskingUtil.maskAll(text));
    }

    /**
     * 띄어 쓴 이름·한글 이름의 값과 JWT·플랫폼 키를 {@link #HIDDEN}으로 덮는다. 글자를 지우기만 하고 새로 보이게 하지 않는다.
     * 줄 끝까지 덮으면 JSON 이 깨져 maskAll 이 필드 이름으로 가리지 못하므로, maskAll 이 JSON 으로 다룰 글이면
     * 그 단계를 먼저 거친다(긴 덩어리를 줄이면 JSON 이 깨지는 글은 해당하지 않는다).
     */
    private static String maskSpelledSecrets(String text) {
        String hidden = hideSpelledSecrets(text);
        return hidden.equals(text) || !isJson(shortenLongRuns(text)) ? hidden : hideSpelledSecrets(MaskingUtil.maskFields(text));
    }

    private static String hideSpelledSecrets(String text) {
        char[] chars = text.toCharArray();
        for (Pattern pattern : List.of(SPELLED_LABEL, JWT, PLATFORM_KEY)) {
            Matcher m = pattern.matcher(text);
            while (m.find()) {
                for (int i = m.start(1); i < m.end(1); i++) {
                    if (!Character.isWhitespace(chars[i])) {
                        chars[i] = HIDDEN;
                    }
                }
            }
        }
        return new String(chars);
    }

    /** maskAll 이 JSON 으로 다루는 글인가(뒤에 다른 글이 이어져도 첫 객체나 배열로 판단하는 것까지 같다). */
    private static boolean isJson(String text) {
        try {
            JsonNode node = JSON.readTree(text);
            return node != null && node.isContainerNode();
        } catch (JsonProcessingException e) {
            return false;
        }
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
            String word = TRAILING_DIGITS.matcher(part.toLowerCase(Locale.ROOT)).replaceAll("");
            if (SECRET_PARTS.contains(word)
                    || word.endsWith("pass") && ORDINARY_PASS_WORDS.stream().noneMatch(word::endsWith)) {
                return true;
            }
        }
        return false;
    }

    /** Authorization 계열 헤더는 스킴과 값이 여럿일 수 있어 줄 끝까지가 값이다. preauthorization 같은 업무 낱말은 뺀다. */
    private static boolean isAuthorizationHeader(String name) {
        String squashed = SEPARATORS.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
        return squashed.endsWith("authorization") && !squashed.endsWith("preauthorization")
                && !squashed.endsWith("reauthorization");
    }

    private static boolean isScheme(String word) {
        String last = word.substring(Math.max(word.lastIndexOf('-'), word.lastIndexOf('.')) + 1); // X-Bearer
        return last.equalsIgnoreCase("bearer") || last.equalsIgnoreCase("basic");
    }

    private static boolean isNameChar(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '.' || c == '-';
    }

    /** 이름 + 구분자. valueStart 는 구분자 바로 뒤, quote 는 이름을 닫은 따옴표(없으면 빈 문자열). */
    private record Label(String name, int valueStart, String quote, boolean secret) {
    }

    /** 왼쪽에서 오른쪽으로 한 번 훑으며 비밀 값을 가린 글을 만든다. 비용은 엄밀한 선형이 아니라 4,000자 제한으로 묶인다. */
    private static final class Scan {

        private final String s;
        private final StringBuilder out;
        private int copied;
        /** 값 전체를 감싼 따옴표를 닫는 자리를 찾지 못했다. 다시 찾지 않는다(제곱 시간 방지). */
        private boolean noClosingWrapper;
        /** valueEnd 의 부가 결과: 끝난 자리가 값을 온전히 닫는 따옴표·괄호·JSON 값의 끝인가. */
        private boolean closed;

        Scan(String s) {
            this.s = s;
            this.out = new StringBuilder(s.length());
        }

        String run() {
            scan(0, s.length(), false);
            return out.append(s, copied, s.length()).toString();
        }

        /** @param wrapped 이미 따옴표 안쪽을 훑는 중이면 true(한 겹만 들어간다) */
        private void scan(int from, int limit, boolean wrapped) {
            int i = from;
            while (i < limit) {
                char c = s.charAt(i);
                if (isNameChar(c)) {
                    i = word(i, limit, wrapped);
                } else if (c == '<') {
                    i = tag(i, limit);
                } else if (c == ':') {
                    i = userInfo(i, limit);
                } else {
                    i++;
                }
            }
        }

        private int word(int start, int limit, boolean wrapped) {
            int end = nameEnd(start, limit);
            Label label = labelAt(start, limit);
            if (label != null && label.secret()) {
                return mask(label.valueStart(), limit, label);
            }
            if (label != null) {
                int open = skipSpace(label.valueStart(), limit);
                String quote = wrapped || noClosingWrapper ? "" : quoteAt(open, limit);
                Label quotedName = quote.isEmpty() ? null : labelAt(open, limit); // msg="token": x 의 "token" 은 값이 아니라 이름
                if (!quote.isEmpty() && quotedName == null) {
                    int afterClose = structuralClose(quote, open + quote.length(), limit);
                    if (afterClose >= 0) {
                        int close = afterClose - quote.length();
                        scan(open + quote.length(), close, true);
                        return close;
                    }
                    noClosingWrapper = true;
                }
                return end;
            }
            if (endsWithScheme(start, end) || isOption(start, end, limit)) {
                return mask(end, limit, null);
            }
            return end;
        }

        /** 비밀 이름의 태그면 속성과 내용을 가린다. 닫는 태그가 없으면 따옴표 없는 값처럼 다룬다. */
        private int tag(int start, int limit) {
            Matcher m = secretTag(start, limit);
            if (m == null) {
                return start + 1;
            }
            int bodyStart = m.end();
            if (m.group(2) != null) {
                replace(m.start(2) + 1, m.end() - 1, MASK);
                if (s.charAt(m.end() - 2) == '/') {
                    return bodyStart;
                }
            }
            int close = closeTag(m, limit);
            if (close < 0) {
                return mask(bodyStart, limit, null);
            }
            replace(bodyStart, close, MASK);
            return close;
        }

        private Matcher secretTag(int start, int limit) {
            Matcher m = OPEN_TAG.matcher(s).region(start, limit);
            if (!m.lookingAt() || !isSecretName(m.group(1).substring(m.group(1).lastIndexOf(':') + 1))) {
                return null;
            }
            // Map<Token> 같은 자바 제네릭은 태그가 아니다
            return start > 0 && isNameChar(s.charAt(start - 1)) && closeTag(m, limit) < 0 ? null : m;
        }

        private int closeTag(Matcher openTag, int limit) {
            int close = s.indexOf("</" + openTag.group(1), openTag.end());
            return close < limit ? close : -1;
        }

        private int userInfo(int colon, int limit) {
            Matcher m = URL_USERINFO.matcher(s).region(colon, limit);
            if (!m.lookingAt()) {
                return colon + 1;
            }
            // "://h&password=a@b" 처럼 사용자 정보 자리에 이름=값 이 있으면, @ 까지만 가려서는 값의 뒤쪽이 남는다.
            for (int i = colon + 3; i < m.end(); i++) {
                if (isNameChar(s.charAt(i))) {
                    Label label = labelAt(i, limit);
                    if (label != null && label.secret() && s.charAt(label.valueStart() - 1) != ':') {
                        int end = valueEnd(label.valueStart(), limit, label);
                        int maskEnd = Math.max(end, m.end() - 1);
                        replace(colon + 3, maskEnd, MASK);
                        return maskEnd;
                    }
                    i = nameEnd(i, limit);
                }
            }
            replace(colon + 3, m.end() - 1, MASK);
            return m.end();
        }

        /** from 뒤의 값을 가리고, 훑기를 이어갈 자리를 돌려준다. */
        private int mask(int from, int limit, Label label) {
            int start = skipSpace(from, limit);
            int end = valueEnd(from, limit, label);
            boolean wasClosed = closed;
            if (end <= start) {
                return start;
            }
            int maskEnd = end;
            if (!wasClosed) {
                maskEnd = trimSpace(start, maskEnd);
                if (maskEnd > start && end < limit && isItemSeparator(s.charAt(maskEnd - 1))) {
                    maskEnd = trimSpace(start, maskEnd - 1);
                }
            }
            if (maskEnd > start) {
                replace(start, maskEnd, quotedMask(start, maskEnd, limit, label, wasClosed));
            }
            return end;
        }

        /** 값을 감싼 따옴표는 남겨 JSON 이 유효하게 한다. 닫는 따옴표가 없으면 여는 것만 남긴다. */
        private String quotedMask(int start, int end, int limit, Label label, boolean wasClosed) {
            String quote = quoteAt(start, limit);
            if (!quote.isEmpty() && wasClosed && end >= start + 2 * quote.length()
                    && s.startsWith(quote, end - quote.length())) {
                return quote + MASK + quote;
            }
            if (!quote.isEmpty() && end == limit) {
                return quote + MASK;
            }
            // {"pin":1234} 처럼 따옴표 없는 JSON 값
            return wasClosed && label != null && quote.isEmpty() ? label.quote() + MASK + label.quote() : MASK;
        }

        /**
         * from(구분자 바로 뒤)에서 시작하는 값이 끝나는 자리. 값 안에서 또 다른 비밀의 이름이나 Bearer/Basic 을 만나면
         * 거기서부터 값이 새로 시작한 것으로 보고 이어 간다.
         */
        private int valueEnd(int from, int limit, Label first) {
            Label label = first;
            boolean wholeLine = label != null && isAuthorizationHeader(label.name());
            boolean afterScheme = label == null;
            int p = from;
            while (true) {
                closed = false;
                int spaceStart = p;
                p = skipSpace(p, limit);
                if (p >= limit) {
                    return limit;
                }
                // 값의 첫머리에 온 이름: 다음 줄의 비밀 이름이면 남기고 끝내며, 아니면(admin:pw, token: pw) 값의 일부로 본다.
                Label inner = labelAt(p, limit);
                if (inner != null && inner.secret()) {
                    if (containsNewline(spaceStart, p)) {
                        return p;
                    }
                    label = inner;
                    wholeLine |= isAuthorizationHeader(inner.name());
                    p = inner.valueStart();
                    continue;
                }
                if (inner != null) {
                    p = inner.valueStart();
                } else {
                    int skipped = skipSchemeOrFiller(p, limit, afterScheme);
                    if (skipped > p) {
                        p = skipped;
                        afterScheme = true;
                        continue;
                    }
                    int prefix = p + 1 < limit && Character.isLetter(s.charAt(p)) ? 1 : 0; // b'..', u"..", N'..'
                    String quote = quoteAt(p + prefix, limit);
                    if (!quote.isEmpty()) {
                        p = structuralClose(quote, p + prefix + quote.length(), limit);
                        if (p < 0) {
                            closed = true;
                            return limit;
                        }
                        // Authorization 은 {"Authorization":"..."} 일 때만 따옴표에서 끝나고, 헤더면 줄 끝까지 간다.
                        if (!wholeLine || label != null && label == first && !label.quote().isEmpty()) {
                            closed = true;
                            return p;
                        }
                    } else if ("([{".indexOf(s.charAt(p)) >= 0) {
                        p = closingBracket(p, limit);
                        if (p < 0) {
                            return limit;
                        }
                        if (label != null && !label.quote().isEmpty() && isStructureAfter(p, limit, "")) {
                            closed = true;
                            return p;
                        }
                    } else if (label != null && !label.quote().isEmpty()) {
                        Matcher literal = JSON_LITERAL.matcher(s).region(p, limit);
                        if (literal.lookingAt()) {
                            closed = true;
                            return literal.end();
                        }
                    }
                }
                int q = p;
                Label merged = null;
                boolean restart = false;
                while (q < limit) {
                    char c = s.charAt(q);
                    if (c == '\n' || c == '\r') {
                        return q;
                    }
                    boolean separated = q > p && isSeparatedBefore(q);
                    boolean nameChar = isNameChar(c);
                    Label next = labelAt(q, limit);
                    if (next != null && next.secret()) {
                        if (separated && !wholeLine) {
                            return q;
                        }
                        merged = next;
                        break;
                    }
                    if (separated && !wholeLine && ANY_LABEL.matcher(s).region(q, limit).lookingAt()) {
                        return q;
                    }
                    if (nameChar) {
                        int end = nameEnd(q, limit);
                        boolean option = isOption(q, end, limit);
                        if (separated && !wholeLine && option) {
                            return q;
                        }
                        q = end;
                        if (option || endsWithScheme(Math.max(p, end - 7), end)) {
                            restart = true;
                            break;
                        }
                        continue;
                    }
                    if (c == '<') {
                        Matcher tag = secretTag(q, limit);
                        if (tag != null && !wholeLine && closeTag(tag, limit) >= 0) {
                            return q;
                        }
                    }
                    String quote = quoteAt(q, limit);
                    if (!quote.isEmpty() && (q == 0 || !Character.isLetterOrDigit(s.charAt(q - 1)))) {
                        q = structuralClose(quote, q + quote.length(), limit);
                        if (q < 0) {
                            return limit;
                        }
                        continue;
                    }
                    q += Math.max(1, quote.length());
                }
                if (merged != null) {
                    label = merged;
                    wholeLine |= isAuthorizationHeader(merged.name());
                    p = merged.valueStart();
                } else if (restart) {
                    label = null;
                    afterScheme = true;
                    p = q;
                } else {
                    return limit;
                }
            }
        }

        /** p 의 낱말이 Bearer/Basic 이거나(afterScheme 이면) 설명 낱말이면 그 뒤 자리, 아니면 p. */
        private int skipSchemeOrFiller(int p, int limit, boolean afterScheme) {
            int end = nameEnd(p, limit);
            if (end == p) {
                // "Bearer" 를 감싼 문장의 닫는 따옴표
                String quote = quoteAt(p, limit);
                boolean adjacent = !quote.isEmpty() && p > 0 && endsWithScheme(Math.max(0, p - 7), p);
                return adjacent && isStructureAfter(p + quote.length(), limit, quote) ? p + quote.length() : p;
            }
            String word = s.substring(p, end);
            if (isScheme(word)) {
                return end;
            }
            boolean sameLineSpace = end < limit && (s.charAt(end) == ' ' || s.charAt(end) == '\t');
            return afterScheme && sameLineSpace && FILLER_WORDS.contains(word.toLowerCase(Locale.ROOT)) ? end : p;
        }

        // ---- 글자 단위 도우미 ----

        /** pos 에서 시작하는 이름표(여는 따옴표 포함 가능). 이름의 중간이면 null. */
        private Label labelAt(int pos, int limit) {
            if (pos > 0 && isNameChar(s.charAt(pos)) && isNameChar(s.charAt(pos - 1))) {
                return null;
            }
            String opening = quoteAt(pos, limit);
            int start = pos + opening.length();
            int end = nameEnd(start, limit);
            if (end == start) {
                return null;
            }
            String quote = quoteAt(end, limit);
            if (!opening.isEmpty() && !opening.equals(quote)) {
                return null; // "abc: def" 는 따옴표 붙은 이름이 아니라 따옴표로 시작한 값이다
            }
            int p = end + quote.length();
            boolean bracket = p < limit && (s.charAt(p) == ')' || s.charAt(p) == ']'); // (token)=(..), user[password]=..
            p = skipSpace(bracket ? p + 1 : p, limit);
            if (p >= limit || s.charAt(p) != '=' && (bracket || s.charAt(p) != ':')) {
                return null;
            }
            boolean arrow = s.charAt(p) == '=' && p + 1 < limit && s.charAt(p + 1) == '>';
            int valueStart = p + (arrow ? 2 : 1);
            String name = s.substring(start, end);
            boolean secret = isSecretName(name);
            if (start > 0 && s.charAt(start - 1) == '\\') {
                name = ESCAPE_LETTERS.matcher(name).replaceFirst("");
            }
            secret = (secret || isScheme(name) || isSecretName(name) || isUrlKeyParameter(start, name))
                    && !isOrdinaryUse(name, valueStart, limit);
            return new Label(name, valueStart, quote, secret);
        }

        /** 이름 그대로 key 인 URL 쿼리 매개변수(?key=, &key=, 이스케이프된 &). 일반 문장 속 key= 는 비밀로 보지 않는다. */
        private boolean isUrlKeyParameter(int start, String name) {
            return name.equalsIgnoreCase("key") && start > 0
                    && ("?&".indexOf(s.charAt(start - 1)) >= 0 || s.startsWith("&amp;", start - 5)
                    || s.startsWith("\\u0026", start - 1) || s.startsWith("\\u003f", start - 1));
        }

        /** 비밀 이름이지만 값의 모양으로 보아 비밀이 아닌 경우: 성공 건수, 메서드 모양, 스택 트레이스의 줄 번호, 예외 설명. */
        private boolean isOrdinaryUse(String name, int valueStart, int limit) {
            Pattern ordinary = name.equalsIgnoreCase("pass") ? PASS_COUNT
                    : name.equalsIgnoreCase("signature") ? METHOD_SHAPE
                    : name.endsWith(".java") || name.endsWith(".kt") ? LINE_NUMBER
                    : s.charAt(valueStart - 1) == ':' && EXCEPTION_NAME.matcher(name).matches() ? EXCEPTION_MESSAGE : null;
            return ordinary != null && ordinary.matcher(s).region(valueStart, limit).lookingAt();
        }

        /** 공백으로 값과 이어진 비밀 옵션(--password 값, -storepass 값). 바로 또 다른 --옵션이 오면 값이 없는 것이다. */
        private boolean isOption(int start, int end, int limit) {
            int value = skipSpace(end, limit);
            return s.charAt(start) == '-' && value > end && value < limit && !s.startsWith("--", value)
                    && isSecretName(s.substring(start, end));
        }

        /** 앞 글자에 붙어 있어도(xBearer) maskAll 과 같이 스킴으로 본다. */
        private boolean endsWithScheme(int start, int end) {
            return end - start >= 6 && s.regionMatches(true, end - 6, "bearer", 0, 6)
                    || end - start >= 5 && s.regionMatches(true, end - 5, "basic", 0, 5);
        }

        private int nameEnd(int from, int limit) {
            int i = from;
            while (i < limit && isNameChar(s.charAt(i))) {
                i++;
            }
            return i;
        }

        private int skipSpace(int from, int limit) {
            int i = from;
            while (i < limit && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
            return i;
        }

        private int trimSpace(int start, int from) {
            int end = from;
            while (end > start && Character.isWhitespace(s.charAt(end - 1))) {
                end--;
            }
            return end;
        }

        private int lineEnd(int from, int limit) {
            int i = from;
            while (i < limit && s.charAt(i) != '\n' && s.charAt(i) != '\r') {
                i++;
            }
            return i;
        }

        private boolean containsNewline(int from, int to) {
            return lineEnd(from, to) < to;
        }

        private static boolean isItemSeparator(char c) {
            return c == ',' || c == ';' || c == '&';
        }

        /** 바로 앞이 공백이나 , ; & 이면 새 항목이 시작하는 자리다. */
        private boolean isSeparatedBefore(int pos) {
            return pos > 0 && (Character.isWhitespace(s.charAt(pos - 1)) || isItemSeparator(s.charAt(pos - 1)));
        }

        /** pos 의 따옴표(앞에 붙은 백슬래시 포함: ", ', \", \\\" ...). 없거나 백슬래시 중간이면 빈 문자열. */
        private String quoteAt(int pos, int limit) {
            if (pos >= limit || pos > 0 && s.charAt(pos) == '\\' && s.charAt(pos - 1) == '\\') {
                return "";
            }
            int i = pos;
            while (i < limit && s.charAt(i) == '\\') {
                i++;
            }
            return i < limit && (s.charAt(i) == '"' || s.charAt(i) == '\'') ? s.substring(pos, i + 1) : "";
        }

        /**
         * 여는 따옴표에 맞는 닫는 따옴표의 바로 뒤. 없으면 -1.
         * 백슬래시 n개로 이스케이프된 깊이에서는 백슬래시 수를 2(n+1)로 나눈 나머지가 n 인 따옴표만 닫는 따옴표다.
         */
        private int closingQuote(String quote, int from, int limit) {
            int depth = quote.length() - 1;
            char mark = quote.charAt(depth);
            for (int i = s.indexOf(mark, from); i >= 0 && i < limit; i = s.indexOf(mark, i + 1)) {
                int slashes = 0;
                while (i - slashes > from && s.charAt(i - slashes - 1) == '\\') {
                    slashes++;
                }
                if (slashes % (2 * (depth + 1)) == depth) {
                    return i + 1;
                }
            }
            return -1;
        }

        /** 닫는 따옴표 가운데 뒤에 글의 구조가 오는 첫 자리의 바로 뒤. 아니면 따옴표도 값의 글자로 본다. 없으면 -1. */
        private int structuralClose(String quote, int from, int limit) {
            int end = closingQuote(quote, from, limit);
            while (end >= 0 && !isStructureAfter(end, limit, quote)) {
                end = closingQuote(quote, end, limit);
            }
            return end;
        }

        /**
         * 닫는 따옴표·괄호 뒤가 글의 구조(공백, 구분자, 닫는 괄호, 다른 종류의 따옴표)인가. 아니면 값이 이어진 것이다.
         * 뒤에 : 나 = 가 오면 방금 닫힌 것은 값이 아니라 이름이므로 구조로 보지 않는다.
         */
        private boolean isStructureAfter(int pos, int limit, String quote) {
            int next = skipSpace(pos, limit);
            if (next >= limit) {
                return true;
            }
            if (s.charAt(next) == ':' || s.charAt(next) == '=') {
                return false;
            }
            char c = s.charAt(pos);
            if (c == '\\' && quoteAt(pos, limit).equals(quote)) {
                return false; // \"\"\" 처럼 같은 따옴표가 이어진다
            }
            return next > pos || ",;&)}]<>|\\".indexOf(c) >= 0
                    || (c == '"' || c == '\'') && !quote.isEmpty() && quote.charAt(quote.length() - 1) != c;
        }

        /** 여는 괄호에 짝이 맞는 닫는 괄호의 바로 뒤(따옴표 안의 괄호는 세지 않는다). 없으면 -1. */
        private int closingBracket(int open, int limit) {
            int depth = 0;
            int i = open;
            while (i < limit) {
                char c = s.charAt(i);
                String quote = quoteAt(i, limit);
                if (!quote.isEmpty() && !Character.isLetterOrDigit(s.charAt(i - 1))) {
                    i = closingQuote(quote, i + quote.length(), limit);
                    if (i < 0) {
                        return -1;
                    }
                    continue;
                }
                if ("([{".indexOf(c) >= 0) {
                    depth++;
                } else if (")]}".indexOf(c) >= 0 && --depth == 0) {
                    return i + 1;
                }
                i++;
            }
            return -1;
        }

        private void replace(int start, int end, String replacement) {
            out.append(s, copied, start).append(replacement);
            copied = end;
        }
    }
}
