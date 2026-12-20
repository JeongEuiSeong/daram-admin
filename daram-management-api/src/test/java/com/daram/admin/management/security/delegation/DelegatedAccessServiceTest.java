package com.daram.admin.management.security.delegation;

import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.domain.UserStatus;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class DelegatedAccessServiceTest {

    private static final String P1 = "sample-service";
    private static final String P2 = "other-service";

    @Autowired
    private DelegatedAccessService service;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;

    private UserEntity viewer;
    private UserEntity admin;

    @BeforeEach
    void setUp() {
        viewer = userRepository.findByUsername("viewer1").orElseThrow();
        admin = userRepository.findByUsername("admin").orElseThrow();
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey(P2).name("Other").build());
    }

    private DelegatedPrincipal principal(UserEntity u, Set<String> projects, Set<String> scopes) {
        return new DelegatedPrincipal(u.getId(), u.getUsername(), CredentialType.MCP_KEY, 1L, "dmk_a1b2c3d4", scopes, projects);
    }

    private DelegatedPrincipal principal(UserEntity u, Set<String> projects) {
        return principal(u, projects, Set.of("reports:read"));
    }

    private void expect(Runnable r, int status, String code) {
        assertThatThrownBy(r::run)
                .isInstanceOfSatisfying(DelegatedAccessDeniedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(status);
                    assertThat(e.getCode()).isEqualTo(code);
                    assertThat(e.getMessage()).isNotBlank();
                });
    }

    @Test
    @DisplayName("키 프로젝트와 현재 멤버십의 교집합만 접근 가능")
    void intersectsKeyProjectsWithMembership() {
        assertThat(service.accessibleProjects(principal(viewer, Set.of(P1, P2)))).containsExactly(P1);
    }

    @Test
    @DisplayName("멤버십을 지우면 즉시 접근이 막힌다")
    void membershipRemovalTakesEffectImmediately() {
        DelegatedPrincipal p = principal(viewer, Set.of(P1));
        service.requireProject(p, P1);
        memberRepository.delete(memberRepository.findByProjectKeyAndUserId(P1, viewer.getId()).orElseThrow());
        memberRepository.flush();
        expect(() -> service.requireProject(p, P1), 403, "PROJECT_NOT_ACCESSIBLE");
    }

    @Test
    @DisplayName("최고 관리자도 키에 담긴 프로젝트로만 제한된다")
    void superAdminLimitedToKeyProjects() {
        assertThat(service.accessibleProjects(principal(admin, Set.of(P1)))).containsExactly(P1);
    }

    @Test
    @DisplayName("보관된 프로젝트는 최고 관리자에게도 제외된다")
    void archivedProjectExcludedEvenForSuperAdmin() {
        ProjectEntity p = projectRepository.findByProjectKey(P1).orElseThrow();
        p.setStatus(ProjectStatus.ARCHIVED);
        projectRepository.saveAndFlush(p);
        assertThat(service.accessibleProjects(principal(admin, Set.of(P1)))).isEmpty();
    }

    @Test
    @DisplayName("멤버가 아닌 프로젝트 키는 요청 대상이 될 수 없다")
    void nonMemberProjectDenied() {
        expect(() -> service.requireProject(principal(viewer, Set.of(P1, P2)), P2), 403, "PROJECT_NOT_ACCESSIBLE");
        expect(() -> service.requireProject(principal(viewer, Set.of(P1)), null), 403, "PROJECT_NOT_ACCESSIBLE");
        expect(() -> service.requireProject(principal(viewer, Set.of(P1)), " "), 403, "PROJECT_NOT_ACCESSIBLE");
    }

    @Test
    @DisplayName("잠김·휴면·비밀번호 변경 필요 계정은 401")
    void lockedDormantMustChangeRejected() {
        DelegatedPrincipal p = principal(viewer, Set.of(P1));
        service.requireActiveOwner(p);

        viewer.setStatus(UserStatus.LOCKED);
        userRepository.saveAndFlush(viewer);
        expect(() -> service.requireActiveOwner(p), 401, "ACCOUNT_LOCKED");

        viewer.setStatus(UserStatus.ACTIVE);
        viewer.setLastLoginAt(Instant.now().minus(91, ChronoUnit.DAYS));
        userRepository.saveAndFlush(viewer);
        expect(() -> service.requireActiveOwner(p), 401, "ACCOUNT_DORMANT");

        viewer.setLastLoginAt(Instant.now());
        viewer.setStatus(UserStatus.DORMANT);
        userRepository.saveAndFlush(viewer);
        expect(() -> service.requireActiveOwner(p), 401, "ACCOUNT_DORMANT");

        viewer.setStatus(UserStatus.ACTIVE);
        viewer.setMustChangePassword(true);
        userRepository.saveAndFlush(viewer);
        expect(() -> service.requireActiveOwner(p), 401, "PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("없는 사용자는 401, 접근 가능 프로젝트는 빈 집합")
    void unknownUser() {
        DelegatedPrincipal ghost = new DelegatedPrincipal(-1L, "ghost", CredentialType.MCP_KEY, 1L, "dmk_x",
                Set.of("reports:read"), Set.of(P1));
        expect(() -> service.requireActiveOwner(ghost), 401, "ACCOUNT_NOT_FOUND");
        assertThat(service.accessibleProjects(ghost)).isEmpty();
        assertThat(service.accessibleProjects(null)).isEmpty();
        expect(() -> service.requireActiveOwner(null), 401, "ACCOUNT_NOT_FOUND");
    }

    @Test
    @DisplayName("범위에 없으면 403")
    void missingScopeIs403() {
        DelegatedPrincipal p = principal(viewer, Set.of(P1), Set.of());
        expect(() -> service.requireScope(p, "reports:read"), 403, "SCOPE_NOT_GRANTED");
        expect(() -> service.requireScope(null, "reports:read"), 403, "SCOPE_NOT_GRANTED");
        service.requireScope(principal(viewer, Set.of(P1)), "reports:read");
    }
}
