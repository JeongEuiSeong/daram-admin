package com.daram.admin.sdk.config.boundary;

/**
 * 설정 경계 위반 1건. 프로퍼티 이름·출처 분류·Origin 설명만 담고 값은 절대 담지 않는다.
 *
 * @param property 프로퍼티 이름 (예: {@code daram.sdk.env-type})
 * @param source   위반 분류
 * @param origin   값이 온 위치 설명 (Origin 문자열, 없으면 null)
 */
public record BoundaryViolation(String property, Source source, String origin) {

    public enum Source {
        /** 이미지 내부 classpath 설정 파일의 리터럴 값 */
        LITERAL_IN_PACKAGED_CONFIG,
        /** classpath 설정 파일의 {@code ${VAR:default}} 에서 VAR 가 없어 기본값이 쓰임 */
        PLACEHOLDER_DEFAULT,
        /** 어느 출처에도 설정되지 않음 */
        NOT_SET
    }
}
