package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.audit.AuditLogService;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.dto.ProjectMemberDto.MemberDto;
import com.daram.admin.management.dto.ProjectMemberDto.UserLookupDto;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.project.ProjectAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 프로젝트 멤버 관리 (SUPER_ADMIN 또는 해당 프로젝트 OPERATOR).
 *
 * <p>권한 상승 차단 규칙 (위반 시 {@link SecurityException} → 403):
 * <ul>
 *   <li>요청자는 SUPER_ADMIN 이거나 해당 프로젝트(ACTIVE)의 OPERATOR 여야 한다 (읽기 API 포함).</li>
 *   <li>대상이 SUPER_ADMIN 계정이면 누구도 멤버로 지정·변경·회수할 수 없다.</li>
 *   <li>비 SUPER_ADMIN 요청자는 자기 자신을 대상으로 할 수 없다.</li>
 * </ul>
 * 비 SUPER_ADMIN 요청자의 변경 결과 프로젝트 OPERATOR가 0명이 되면 {@link IllegalStateException} → 409.
 * 같은 프로젝트의 멤버 변경은 프로젝트 행 쓰기 잠금으로 직렬화해 동시 상호 강등을 막는다.
 */
@Service
@RequiredArgsConstructor
public class ProjectMemberService {

    private final ProjectMemberRepository memberRepository;
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final ProjectAccessService projectAccessService;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<MemberDto> list(String projectKey, String actorUsername) {
        UserEntity actor = actor(actorUsername);
        requireManager(actor, projectKey);
        requireProject(projectKey);
        List<ProjectMemberEntity> members = memberRepository.findByProjectKey(projectKey);
        Map<Long, UserEntity> users = userRepository.findAllById(members.stream().map(ProjectMemberEntity::getUserId).toList())
                .stream().collect(Collectors.toMap(UserEntity::getId, Function.identity()));
        return members.stream()
                .filter(m -> users.containsKey(m.getUserId()))
                .filter(m -> users.get(m.getUserId()).getRole() != RoleType.SUPER_ADMIN)
                .map(m -> toDto(m, users.get(m.getUserId())))
                .sorted(Comparator.comparing(MemberDto::username))
                .toList();
    }

    @Transactional
    public MemberDto upsert(String projectKey, Long targetUserId, ProjectRole role, String actorUsername) {
        if (role == null) {
            throw new IllegalArgumentException("역할(role)은 OPERATOR 또는 VIEWER 여야 합니다.");
        }
        UserEntity actor = actor(actorUsername);
        lockProject(projectKey);
        requireManager(actor, projectKey);
        UserEntity target = target(actor, targetUserId);

        Optional<ProjectMemberEntity> existing = memberRepository.findByProjectKeyAndUserId(projectKey, targetUserId);
        if (existing.isEmpty()) {
            ProjectMemberEntity saved = memberRepository.save(ProjectMemberEntity.builder()
                    .projectKey(projectKey).userId(targetUserId).projectRole(role).grantedBy(actorUsername)
                    .createdAt(Instant.now(clock)).updatedAt(Instant.now(clock)).build());
            auditLogService.log("GRANT_PROJECT_ROLE", "ProjectMember", projectKey + ":" + target.getUsername(),
                    actorUsername, "{\"projectKey\":\"" + projectKey + "\",\"user\":\"" + target.getUsername()
                            + "\",\"role\":\"" + role + "\"}");
            return toDto(saved, target);
        }

        ProjectMemberEntity member = existing.get();
        ProjectRole before = member.getProjectRole();
        if (before == role) {
            return toDto(member, target);
        }
        if (before == ProjectRole.OPERATOR) {
            requireOperatorRemains(actor, projectKey);
        }
        member.setProjectRole(role);
        member.setGrantedBy(actorUsername);
        member.setUpdatedAt(Instant.now(clock));
        memberRepository.save(member);
        auditLogService.log("CHANGE_PROJECT_ROLE", "ProjectMember", projectKey + ":" + target.getUsername(),
                actorUsername, "{\"projectKey\":\"" + projectKey + "\",\"user\":\"" + target.getUsername()
                        + "\",\"before\":\"" + before + "\",\"after\":\"" + role + "\"}");
        return toDto(member, target);
    }

    @Transactional
    public void revoke(String projectKey, Long targetUserId, String actorUsername) {
        UserEntity actor = actor(actorUsername);
        lockProject(projectKey);
        requireManager(actor, projectKey);
        UserEntity target = target(actor, targetUserId);

        ProjectMemberEntity member = memberRepository.findByProjectKeyAndUserId(projectKey, targetUserId)
                .orElseThrow(() -> new NoSuchElementException("해당 프로젝트의 멤버가 아닙니다."));
        if (member.getProjectRole() == ProjectRole.OPERATOR) {
            requireOperatorRemains(actor, projectKey);
        }
        memberRepository.delete(member);
        auditLogService.log("REVOKE_PROJECT_ROLE", "ProjectMember", projectKey + ":" + target.getUsername(),
                actorUsername, "{\"projectKey\":\"" + projectKey + "\",\"user\":\"" + target.getUsername()
                        + "\",\"before\":\"" + member.getProjectRole() + "\"}");
    }

    /**
     * 아이디 정확 일치 검색 (멤버 추가용). 해당 프로젝트 OPERATOR 또는 SUPER_ADMIN만 호출 가능.
     * {id, username}만 반환하며, SUPER_ADMIN 계정은 존재하지 않는 것처럼 빈 결과를 돌려준다.
     */
    @Transactional(readOnly = true)
    public Optional<UserLookupDto> findUserByExactUsername(String projectKey, String username, String actorUsername) {
        UserEntity actor = actor(actorUsername);
        requireManager(actor, projectKey);
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findByUsername(username)
                .filter(u -> u.getRole() != RoleType.SUPER_ADMIN)
                .map(u -> new UserLookupDto(u.getId(), u.getUsername()));
    }

    private UserEntity actor(String actorUsername) {
        if (actorUsername == null) {
            throw new SecurityException("로그인이 필요합니다.");
        }
        return userRepository.findByUsername(actorUsername)
                .orElseThrow(() -> new SecurityException("요청자를 확인할 수 없습니다."));
    }

    private static boolean isSuperAdmin(UserEntity user) {
        return user.getRole() == RoleType.SUPER_ADMIN;
    }

    /** SUPER_ADMIN 이거나 이 프로젝트(ACTIVE)의 OPERATOR 여야 한다. 매 호출 DB 기준. */
    private void requireManager(UserEntity actor, String projectKey) {
        if (isSuperAdmin(actor)) {
            return;
        }
        if (projectAccessService.roleOf(actor.getId(), projectKey).filter(r -> r == ProjectRole.OPERATOR).isEmpty()) {
            throw new SecurityException("이 프로젝트의 멤버를 관리할 권한이 없습니다. (프로젝트 OPERATOR 필요)");
        }
    }

    private void requireProject(String projectKey) {
        if (!projectRepository.existsByProjectKey(projectKey)) {
            throw new NoSuchElementException("프로젝트를 찾을 수 없습니다: " + projectKey);
        }
    }

    private void lockProject(String projectKey) {
        projectRepository.findByProjectKeyForUpdate(projectKey)
                .orElseThrow(() -> new NoSuchElementException("프로젝트를 찾을 수 없습니다: " + projectKey));
    }

    private UserEntity target(UserEntity actor, Long targetUserId) {
        if (targetUserId == null) {
            throw new IllegalArgumentException("대상 사용자 ID가 필요합니다.");
        }
        UserEntity target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new NoSuchElementException("대상 사용자를 찾을 수 없습니다."));
        if (isSuperAdmin(target)) {
            throw new SecurityException("최고관리자 계정은 프로젝트 멤버로 지정하거나 변경할 수 없습니다.");
        }
        if (!isSuperAdmin(actor) && actor.getId().equals(target.getId())) {
            throw new SecurityException("자기 자신의 프로젝트 역할은 변경하거나 회수할 수 없습니다.");
        }
        return target;
    }

    /** 대상 OPERATOR를 제거·강등한 뒤에도 OPERATOR가 1명 이상 남아야 한다 (SUPER_ADMIN 예외). */
    private void requireOperatorRemains(UserEntity actor, String projectKey) {
        if (isSuperAdmin(actor)) {
            return;
        }
        if (memberRepository.countByProjectKeyAndProjectRole(projectKey, ProjectRole.OPERATOR) <= 1) {
            throw new IllegalStateException("프로젝트의 마지막 OPERATOR는 강등하거나 회수할 수 없습니다.");
        }
    }

    private static MemberDto toDto(ProjectMemberEntity m, UserEntity u) {
        return new MemberDto(u.getId(), u.getUsername(), u.getEmail(), m.getProjectRole(), m.getGrantedBy(), m.getUpdatedAt());
    }
}
