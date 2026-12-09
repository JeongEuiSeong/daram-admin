package com.daram.admin.management.service;

import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class ProjectMemberMigrationTest {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;

    @Test
    @DisplayName("SUPER_ADMIN이 아닌 기존 사용자는 모든 프로젝트에 기존 역할로 매핑된다")
    void existingNonSuperUsersAreMappedToAllProjectsWithTheirRole() {
        Long op = userRepository.findByUsername("operator1").orElseThrow().getId();
        Long viewer = userRepository.findByUsername("viewer1").orElseThrow().getId();
        Long admin = userRepository.findByUsername("admin").orElseThrow().getId();
        assertThat(memberRepository.findByProjectKeyAndUserId("sample-service", op)).get()
                .extracting(ProjectMemberEntity::getProjectRole).isEqualTo(ProjectRole.OPERATOR);
        assertThat(memberRepository.findByProjectKeyAndUserId("sample-service", viewer)).get()
                .extracting(ProjectMemberEntity::getProjectRole).isEqualTo(ProjectRole.VIEWER);
        assertThat(memberRepository.findByUserId(admin)).isEmpty();
    }

    @Test
    @DisplayName("프로젝트는 기본 ACTIVE 상태이다")
    void projectsDefaultToActive() {
        assertThat(projectRepository.findByProjectKey("sample-service").orElseThrow().getStatus())
                .isEqualTo(ProjectStatus.ACTIVE);
    }
}
