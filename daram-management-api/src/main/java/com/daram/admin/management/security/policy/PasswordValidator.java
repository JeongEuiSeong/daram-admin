package com.daram.admin.management.security.policy;

import java.util.regex.Pattern;

/**
 * 금융권 수준 비밀번호 복잡도 검증기 (전자금융감독규정 준수)
 * - 길이: 최소 8자 이상, 64자 이하
 * - 조합: 영문 대문자, 소문자, 숫자, 특수문자 중 3종류 이상 필수 포함
 * - 연속성/반복성: 3자리 이상 동일 문자 반복 금지
 * - 아이디 포함 금지
 */
public final class PasswordValidator {

    private static final Pattern UPPER_CASE = Pattern.compile("[A-Z]");
    private static final Pattern LOWER_CASE = Pattern.compile("[a-z]");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern SPECIAL = Pattern.compile("[!@#$%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>/?~]");

    private PasswordValidator() {}

    public static void validate(String password, String username) {
        if (password == null || password.length() < 8 || password.length() > 64) {
            throw new IllegalArgumentException("비밀번호는 최소 8자 이상, 64자 이하여야 합니다.");
        }

        int score = 0;
        if (UPPER_CASE.matcher(password).find()) score++;
        if (LOWER_CASE.matcher(password).find()) score++;
        if (DIGIT.matcher(password).find()) score++;
        if (SPECIAL.matcher(password).find()) score++;

        if (score < 3) {
            throw new IllegalArgumentException("비밀번호는 영문 대문자, 소문자, 숫자, 특수문자 중 3종류 이상을 반드시 조합해야 합니다.");
        }

        if (username != null && !username.isBlank() && password.toLowerCase().contains(username.toLowerCase())) {
            throw new IllegalArgumentException("비밀번호에 사용자 아이디를 포함할 수 없습니다.");
        }

        // 3자리 동일 문자 연속 금지 (예: aaa, 111)
        for (int i = 0; i < password.length() - 2; i++) {
            if (password.charAt(i) == password.charAt(i + 1) && password.charAt(i) == password.charAt(i + 2)) {
                throw new IllegalArgumentException("동일한 문자를 3회 이상 연속으로 사용할 수 없습니다.");
            }
        }
    }
}
