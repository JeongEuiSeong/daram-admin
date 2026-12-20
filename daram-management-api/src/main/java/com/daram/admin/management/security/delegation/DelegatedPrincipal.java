package com.daram.admin.management.security.delegation;

import java.util.Set;

/**
 * 키 주인의 권한 일부를 위임받아 요청하는 주체. 실제 권한은 여기 담긴 값이 아니라
 * {@link DelegatedAccessService}가 요청마다 DB에서 다시 계산한다.
 *
 * @param credentialLabel 로그·감사용 표시 이름 (예: dmk_a1b2c3d4, 비밀 부분 아님)
 */
public record DelegatedPrincipal(
        Long userId,
        String username,
        CredentialType credentialType,
        Long credentialId,
        String credentialLabel,
        Set<String> scopes,
        Set<String> projectKeys) {

    public DelegatedPrincipal {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        projectKeys = projectKeys == null ? Set.of() : Set.copyOf(projectKeys);
    }
}
