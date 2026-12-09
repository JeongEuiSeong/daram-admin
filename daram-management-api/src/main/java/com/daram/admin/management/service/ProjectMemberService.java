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
 * <p>권한 상승·정보 노출 차단 규칙:
 * <ul>
 *   <li>R12: OPERATOR 역할의 부여·변경·회수는 SUPER_ADMIN 전용. 운영자는 VIEWER 만 다룬다(OPERATOR 대상 → 403).</li>
 *   <li>요청자는 SUPER_ADMIN 이거나 해당 프로젝트(ACTIVE)의 OPERATOR 여야 한다 (읽기 포함, 아니면 403).</li>
 *   <li>신규 추가는 아이디 정확 일치({@link #add})로만 한다. 없는 아이디·SUPER_ADMIN 계정·요청자 자신은
 *       모두 동일한 404 로 응답해 존재 여부 외 정보(최고관리자 여부 등)를 구분할 수 없게 한다.</li>
 *   <li>역할 변경·회수({@link #changeRole}, {@link #revoke})는 이미 이 프로젝트의 멤버인 사용자만 대상으로 한다.
 *       그 외 userId(없음·SUPER_ADMIN·다른 프로젝트 소속)와 비 SUPER_ADMIN 요청자 자신은 동일한 404.
 *       userId 순회로 다른 프로젝트 사용자의 아이디·이메일을 수집할 수 없다.</li>
 * </ul>
 * 비 SUPER_ADMIN 요청자의 변경 결과 프로젝트 OPERATOR가 0명이 되면 {@link IllegalStateException} → 409.
 * 같은 프로젝트의 멤버 변경은 프로젝트 행 쓰기 잠금으로 직렬화하고, 잠금 후 요청자 역할을 재확인한다.
 */
@Service
@RequiredArgsConstructor
public class ProjectMemberService {

    /** 대상 없음·SUPER_ADMIN·자기 자신·비멤버 모두에 쓰는 동일 메시지 (응답 본문으로 구분 불가). */
    public static final String TARGET_NOT_FOUND = "대상 사용자를 찾을 수 없습니다.";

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

    /** 신규 멤버 추가 (아이디 정확 일치). 이미 멤버면 409 — 역할 변경은 {@link #changeRole}. */
    @Transactional
    public MemberDto add(String projectKey, String username, ProjectRole role, String actorUsername) {
        requireRole(role);
        UserEntity actor = actor(actorUsername);
        requireManager(actor, projectKey);
        lockProject(projectKey);
        requireManager(actor, projectKey);
        requireMayGrant(actor, role);

        UserEntity target = (username == null || username.isBlank()) ? null
                : userRepository.findByUsername(username).orElse(null);
        if (target == null || isSuperAdmin(target) || target.getId().equals(actor.getId())) {
            throw new NoSuchElementException(TARGET_NOT_FOUND);
        }
        if (memberRepository.findByProjectKeyAndUserId(projectKey, target.getId()).isPresent()) {
            throw new IllegalStateException("이미 이 프로젝트의 멤버입니다. 역할 변경을 사용하세요.");
        }
        ProjectMemberEntity saved = memberRepository.save(ProjectMemberEntity.builder()
                .projectKey(projectKey).userId(target.getId()).projectRole(role).grantedBy(actorUsername)
                .createdAt(Instant.now(clock)).updatedAt(Instant.now(clock)).build());
        auditLogService.log("GRANT_PROJECT_ROLE", "ProjectMember", projectKey + ":" + target.getUsername(),
                actorUsername, "{\"projectKey\":\"" + projectKey + "\",\"user\":\"" + target.getUsername()
                        + "\",\"role\":\"" + role + "\"}");
        return toDto(saved, target);
    }

    /** 기존 멤버의 역할 변경. 이 프로젝트 멤버가 아닌 userId 는 404. */
    @Transactional
    public MemberDto changeRole(String projectKey, Long targetUserId, ProjectRole role, String actorUsername) {
        requireRole(role);
        UserEntity actor = actor(actorUsername);
        requireManager(actor, projectKey);
        lockProject(projectKey);
        requireManager(actor, projectKey);
        ProjectMemberEntity member = existingMember(actor, projectKey, targetUserId);
        UserEntity target = existingTarget(member);
        requireMayModify(actor, member);
        requireMayGrant(actor, role);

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

    /** 기존 멤버 회수. 이 프로젝트 멤버가 아닌 userId 는 404. */
    @Transactional
    public void revoke(String projectKey, Long targetUserId, String actorUsername) {
        UserEntity actor = actor(actorUsername);
        requireManager(actor, projectKey);
        lockProject(projectKey);
        requireManager(actor, projectKey);
        ProjectMemberEntity member = existingMember(actor, projectKey, targetUserId);
        UserEntity target = existingTarget(member);
        requireMayModify(actor, member);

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

    private static void requireRole(ProjectRole role) {
        if (role == null) {
            throw new IllegalArgumentException("역할(role)은 OPERATOR 또는 VIEWER 여야 합니다.");
        }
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

    /** R12: OPERATOR 역할 부여는 SUPER_ADMIN 전용. */
    private void requireMayGrant(UserEntity actor, ProjectRole role) {
        if (!isSuperAdmin(actor) && role == ProjectRole.OPERATOR) {
            throw new SecurityException("운영자(OPERATOR) 권한은 최고관리자만 부여할 수 있습니다.");
        }
    }

    /** R12: 비 SUPER_ADMIN 은 현재 VIEWER 인 멤버만 변경/회수할 수 있다. */
    private void requireMayModify(UserEntity actor, ProjectMemberEntity member) {
        if (!isSuperAdmin(actor) && member.getProjectRole() == ProjectRole.OPERATOR) {
            throw new SecurityException("운영자(OPERATOR) 권한은 최고관리자만 변경할 수 있습니다.");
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

    /** 이 프로젝트의 기존 멤버십. 없거나 비 SUPER_ADMIN 요청자 자신이면 동일한 404. */
    private ProjectMemberEntity existingMember(UserEntity actor, String projectKey, Long targetUserId) {
        if (targetUserId == null || (!isSuperAdmin(actor) && actor.getId().equals(targetUserId))) {
            throw new NoSuchElementException(TARGET_NOT_FOUND);
        }
        return memberRepository.findByProjectKeyAndUserId(projectKey, targetUserId)
                .orElseThrow(() -> new NoSuchElementException(TARGET_NOT_FOUND));
    }

    private UserEntity existingTarget(ProjectMemberEntity member) {
        return userRepository.findById(member.getUserId())
                .filter(u -> !isSuperAdmin(u))
                .orElseThrow(() -> new NoSuchElementException(TARGET_NOT_FOUND));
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
