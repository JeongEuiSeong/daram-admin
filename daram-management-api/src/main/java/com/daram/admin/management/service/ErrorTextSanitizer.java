package com.daram.admin.management.service;

import com.daram.admin.common.util.MaskingUtil;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실행 오류 메시지를 MCP 응답에 내보내기 전에 가리고 자른다. 순서는 항상 "제한 → 가리기 → 자르기"다.
 * <ul>
 *   <li>원문은 4,000자로 제한하고, 잘린 끝의 미완성 토큰은 버린다(반쪽짜리 비밀이 남지 않게).</li>
 *   <li>공백 없이 200자를 넘는 덩어리는 통째로 생략한다. 불투명한 긴 문자열은 보고에 쓸모가 없고,
 *       MaskingUtil 의 정규식(이메일 등)이 긴 덩어리에서 제곱 시간이 걸리는 것도 막는다.</li>
 *   <li>우리 규칙의 정규식은 모두 선형이다(소유적 수량자, 이름 검사는 매치 뒤 코드에서).</li>
 * </ul>
 * 알려진 한계: 따옴표 없는 값에 공백이 들어 있으면(예: {@code password=abc def}) 첫 단어만 가려진다.
 * 이름 없는 비밀(키 라벨 없는 임의 문자열)은 가릴 수 없다.
 */
public final class ErrorTextSanitizer {

    static final int ERROR_MAX_LEN = 500;
    static final int RAW_MAX_LEN = 4_000;
    static final int MAX_RUN_LEN = 200;
    private static final String MASK = "********";
    private static final String OMITTED = "[긴 문자열 생략]";

    private static final Pattern LONG_RUN = Pattern.compile("\\S{" + (MAX_RUN_LEN + 1) + ",}");

    /** scheme://user:password@host 의 사용자 정보. */
    private static final Pattern URL_USERINFO = Pattern.compile("([a-zA-Z][a-zA-Z0-9+.\\-]*+://)[^\\s/?#]*@");

    /** Authorization 계열 헤더는 이름 뒤 줄 끝까지(스킴과 값이 여럿일 수 있다). */
    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)(?<![\\w.-])((?:proxy-)?authorization(?:\\\\?[\"'])?\\s*+[=:]\\s*+)[^\\r\\n]*+");

    private static final Pattern XML_ELEMENT = Pattern.compile("<([\\w.-]++)>([^<]*+)</\\1>");

    /** --password 값 (공백으로 구분된 명령행 옵션). */
    private static final Pattern CLI_OPTION = Pattern.compile("(?<![\\w.-])(--[\\w-]++)(\\s++)(?!-)(\\S++)");

    /** 이름 + 구분자. 이름이 비밀인지는 매치 뒤에 코드로 판단한다. 따옴표와 이스케이프된 따옴표(\")를 허용한다. */
    private static final Pattern NAME_SEPARATOR = Pattern.compile(
            "(?<![\\w.-])(?:\\\\?[\"'])?([\\w.-]++)(?:\\\\?[\"'])?\\s*+[=:]\\s*+");

    /** 구분자 뒤의 값: 이스케이프된 JSON 문자열, 큰따옴표, 작은따옴표(백슬래시 이스케이프 허용), 공백 전까지. */
    private static final Pattern VALUE = Pattern.compile(
            "\\\\\"(?:(?!\\\\\")[\\s\\S])*+\\\\\""
                    + "|\"(?:[^\"\\\\]|\\\\[\\s\\S])*+\""
                    + "|'(?:[^'\\\\]|\\\\[\\s\\S])*+'"
                    + "|\\S++");

    private static final Pattern NAME_PARTS = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|[_.\\-]+");

    private static final Set<String> SECRET_WORDS = Set.of(
            "password", "passwd", "pwd", "passphrase", "secret", "secrets", "token", "tokens",
            "credential", "credentials", "apikey", "accesskey", "privatekey", "servicekey", "secretkey",
            "signingkey", "encryptionkey", "cvv", "cvc");
    private static final Set<String> KEY_QUALIFIERS = Set.of(
            "api", "access", "private", "service", "secret", "signing", "encryption");

    private ErrorTextSanitizer() {
    }

    public static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String text = LONG_RUN.matcher(bound(raw)).replaceAll(OMITTED);
        text = URL_USERINFO.matcher(text).replaceAll("$1" + MASK + "@");
        text = AUTH_HEADER.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + MASK));
        text = maskXmlElements(text);
        text = maskCliOptions(text);
        text = maskNamedValues(text);
        text = MaskingUtil.maskAll(text);
        return cut(text);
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
            if (!isSecretName(name.group(1))) {
                continue;
            }
            value.region(name.end(), text.length());
            if (value.lookingAt()) {
                out.append(text, copied, name.end()).append(MASK);
                copied = value.end();
                pos = value.end();
            }
        }
        return out.append(text, copied, text.length()).toString();
    }

    /** 이름을 단어로 쪼개(snake/kebab/camelCase) 단어 단위로 판단한다. monkey 처럼 key 가 들어있기만 한 이름은 비밀이 아니다. */
    private static boolean isSecretName(String name) {
        String[] parts = NAME_PARTS.split(name);
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].toLowerCase(java.util.Locale.ROOT);
            if (SECRET_WORDS.contains(p)) {
                return true;
            }
            if (p.equals("key") && i > 0 && KEY_QUALIFIERS.contains(parts[i - 1].toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
