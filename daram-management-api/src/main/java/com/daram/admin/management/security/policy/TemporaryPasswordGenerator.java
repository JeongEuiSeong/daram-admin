package com.daram.admin.management.security.policy;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 관리자 초기화용 임시 비밀번호(16자). 대·소문자, 숫자, 특수문자를 모두 넣고 헷갈리는 문자(I, O, l, 0, 1)는 뺀다.
 * 같은 문자 3연속처럼 {@link PasswordValidator} 를 통과하지 못하는 조합은 다시 만든다.
 */
@Component
public class TemporaryPasswordGenerator {

    static final int LENGTH = 16;
    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String DIGIT = "23456789";
    private static final String SPECIAL = "!@#$%^&*";
    private static final String ALL = UPPER + LOWER + DIGIT + SPECIAL;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        while (true) {
            List<Character> chars = new ArrayList<>(LENGTH);
            chars.add(pick(UPPER));
            chars.add(pick(LOWER));
            chars.add(pick(DIGIT));
            chars.add(pick(SPECIAL));
            while (chars.size() < LENGTH) {
                chars.add(pick(ALL));
            }
            Collections.shuffle(chars, random);
            StringBuilder sb = new StringBuilder(LENGTH);
            chars.forEach(sb::append);
            String candidate = sb.toString();
            try {
                PasswordValidator.validate(candidate, null);
                return candidate;
            } catch (IllegalArgumentException retry) {
                // 같은 문자 3연속 등: 다시 만든다
            }
        }
    }

    private char pick(String pool) {
        return pool.charAt(random.nextInt(pool.length()));
    }
}
