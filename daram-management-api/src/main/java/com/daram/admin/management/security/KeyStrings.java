package com.daram.admin.management.security;

import java.security.SecureRandom;

/** 키 prefix·비밀 생성용 영숫자 무작위 문자열. SDK 키와 MCP 키가 함께 쓴다. */
public final class KeyStrings {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private KeyStrings() {
    }

    public static String randomAlphanumeric(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
