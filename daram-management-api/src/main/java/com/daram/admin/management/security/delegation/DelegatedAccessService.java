package com.daram.admin.management.security.delegation;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserStatus;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.policy.DormancyPolicy;
import com.daram.admin.management.security.project.ProjectAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 위임 주체의 실제 권한 계산. 결과는 항상
 * (키의 프로젝트) ∩ (키 주인이 지금 접근 가능한 프로젝트) ∩ (ACTIVE 프로젝트)이며,
 * 요청마다 DB에서 계산하고 캐시하지 않는다. 판단할 수 없으면 거부한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DelegatedAccessService {

    private final UserRepository userRepository;
    private final ProjectRepository projectRepository;
    private final ProjectAccessService projectAccessService;
    private final Clock clock;

    /** 키 주인이 ACTIVE이고 휴면 기준 이내이며 비밀번호 변경 대기 상태가 아니어야 한다. */
    public void requireActiveOwner(DelegatedPrincipal p) {
        UserEntity user = findOwner(p).orElseThrow(() -> new DelegatedAccessDeniedException(
                401, "ACCOUNT_NOT_FOUND", "키 소유 계정을 찾을 수 없습니다."));
        if (user.getStatus() == UserStatus.LOCKED) {
            throw new DelegatedAccessDeniedException(401, "ACCOUNT_LOCKED", "키 소유 계정이 잠겨 있습니다.");
        }
        if (user.getStatus() == UserStatus.DORMANT || DormancyPolicy.isPastDormancy(user, clock.instant())) {
            throw new DelegatedAccessDeniedException(401, "ACCOUNT_DORMANT", "키 소유 계정이 휴면 상태입니다.");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new DelegatedAccessDeniedException(401, "ACCOUNT_LOCKED", "키 소유 계정을 사용할 수 없습니다.");
        }
        if (Boolean.TRUE.equals(user.getMustChangePassword())) {
            throw new DelegatedAccessDeniedException(401, "PASSWORD_CHANGE_REQUIRED",
                    "키 소유 계정의 비밀번호 변경이 필요합니다.");
        }
    }

    public void requireScope(DelegatedPrincipal p, String scope) {
        if (p == null || scope == null || !p.scopes().contains(scope)) {
            throw new DelegatedAccessDeniedException(403, "SCOPE_NOT_GRANTED", "이 키에는 해당 범위 권한이 없습니다.");
        }
    }

    /** 키 프로젝트 ∩ 주인의 현재 접근 가능 프로젝트(최고 관리자는 ACTIVE 전체). 주인이 없으면 빈 집합. */
    public Set<String> accessibleProjects(DelegatedPrincipal p) {
        if (p == null || p.projectKeys().isEmpty()) {
            return Set.of();
        }
        Optional<UserEntity> owner = findOwner(p);
        if (owner.isEmpty()) {
            return Set.of();
        }
        Set<String> result = new HashSet<>();
        if (owner.get().getRole() == RoleType.SUPER_ADMIN) {
            for (ProjectEntity project : projectRepository.findByProjectKeyIn(p.projectKeys())) {
                if (project.getStatus() == ProjectStatus.ACTIVE) {
                    result.add(project.getProjectKey());
                }
            }
        } else {
            Set<String> memberOf = projectAccessService.rolesOf(p.userId()).keySet();
            result = p.projectKeys().stream().filter(memberOf::contains).collect(Collectors.toCollection(HashSet::new));
        }
        return Set.copyOf(result);
    }

    public void requireProject(DelegatedPrincipal p, String projectKey) {
        if (projectKey == null || projectKey.isBlank() || !accessibleProjects(p).contains(projectKey)) {
            throw new DelegatedAccessDeniedException(403, "PROJECT_NOT_ACCESSIBLE", "접근할 수 없는 프로젝트입니다.");
        }
    }

    private Optional<UserEntity> findOwner(DelegatedPrincipal p) {
        if (p == null || p.userId() == null) {
            return Optional.empty();
        }
        return userRepository.findById(p.userId());
    }
}
