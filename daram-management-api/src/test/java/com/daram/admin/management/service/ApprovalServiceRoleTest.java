package com.daram.admin.management.service;

import com.daram.admin.common.enums.DraftStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.enums.RoleType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.ExternalSystemModel;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** ApprovalService를 직접 호출(인터셉터 우회)해 서비스 계층의 승인 자격 검사를 검증한다. */
@SpringBootTest
@Transactional
class ApprovalServiceRoleTest {

    private static final String KEY = "sample-service";
    private static final EnvironmentType ENV = EnvironmentType.DEV;

    @Autowired
    private ApprovalService approvalService;
    @Autowired
    private DraftService draftService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;

    @BeforeEach
    void setUp() {
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("Other").build());
        UserEntity otherOp = userRepository.saveAndFlush(UserEntity.builder()
                .username("other-op").passwordHash("x").email("o@example.com").role(RoleType.OPERATOR).build());
        memberRepository.saveAndFlush(ProjectMemberEntity.builder()
                .projectKey("p-other").userId(otherOp.getId()).projectRole(ProjectRole.OPERATOR).grantedBy("test").build());

        ConfigurationSnapshot snapshot = ConfigurationSnapshot.builder()
                .externalSystems(List.of(ExternalSystemModel.builder()
                        .systemId("s1").baseUrl("https://example.com").build()))
                .build();
        draftService.saveOrUpdateDraft(KEY, ENV, snapshot, "operator1");
        draftService.validateDraft(KEY, ENV);
        approvalService.requestApproval(KEY, ENV, "operator1");
    }

    @Test
    @DisplayName("VIEWER는 서비스 계층에서도 승인/반려할 수 없다")
    void viewerRejected() {
        assertThatThrownBy(() -> approvalService.approve(KEY, ENV, "viewer1")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> approvalService.reject(KEY, ENV, "viewer1", "r")).isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("다른 프로젝트의 OPERATOR는 승인/반려할 수 없다")
    void otherProjectOperatorRejected() {
        assertThatThrownBy(() -> approvalService.approve(KEY, ENV, "other-op")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> approvalService.reject(KEY, ENV, "other-op", "r")).isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("요청자 본인은 승인/반려할 수 없다")
    void requesterRejected() {
        assertThatThrownBy(() -> approvalService.approve(KEY, ENV, "operator1")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> approvalService.reject(KEY, ENV, "operator1", "r")).isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("요청자가 아닌 SUPER_ADMIN은 승인할 수 있다")
    void superAdminAllowed() {
        assertThat(approvalService.approve(KEY, ENV, "admin").getStatus()).isEqualTo(DraftStatus.APPROVED);
    }

    @Test
    @DisplayName("요청자가 아닌 SUPER_ADMIN은 반려할 수 있다")
    void superAdminCanReject() {
        assertThat(approvalService.reject(KEY, ENV, "admin", "r").getStatus()).isEqualTo(DraftStatus.REJECTED);
    }

    private void addOperator(String username, String grantedBy) {
        UserEntity u = userRepository.saveAndFlush(UserEntity.builder()
                .username(username).passwordHash("x").email(username + "@example.com").role(RoleType.OPERATOR).build());
        memberRepository.saveAndFlush(ProjectMemberEntity.builder()
                .projectKey(KEY).userId(u.getId()).projectRole(ProjectRole.OPERATOR).grantedBy(grantedBy).build());
    }

    @Test
    @DisplayName("R10: 요청자가 권한을 부여한 OPERATOR(부계정)는 승인/반려할 수 없다")
    void requesterGrantedOperatorRejected() {
        addOperator("sock-op", "operator1");
        assertThatThrownBy(() -> approvalService.approve(KEY, ENV, "sock-op")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> approvalService.reject(KEY, ENV, "sock-op", "r")).isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("R10: 다른 사람(admin)이 권한을 부여한 OPERATOR는 승인할 수 있다")
    void operatorGrantedByAdminCanApprove() {
        addOperator("colleague-op", "admin");
        assertThat(approvalService.approve(KEY, ENV, "colleague-op").getStatus()).isEqualTo(DraftStatus.APPROVED);
    }

    @Test
    @DisplayName("R10: seed 가 부여한 OPERATOR는 반려할 수 있다")
    void operatorGrantedBySeedCanReject() {
        addOperator("seed-op", "seed");
        assertThat(approvalService.reject(KEY, ENV, "seed-op", "r").getStatus()).isEqualTo(DraftStatus.REJECTED);
    }
}
