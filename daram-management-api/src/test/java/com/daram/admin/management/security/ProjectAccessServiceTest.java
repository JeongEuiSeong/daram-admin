package com.daram.admin.management.security;

import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.ProjectStatus;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.security.project.ProjectAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class ProjectAccessServiceTest {

    @Autowired
    private ProjectAccessService service;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectRepository projectRepository;

    private Long op1Id;
    private Long viewer1Id;

    @BeforeEach
    void setUp() {
        op1Id = userRepository.findByUsername("operator1").orElseThrow().getId();
        viewer1Id = userRepository.findByUsername("viewer1").orElseThrow().getId();
    }

    private void archive(String projectKey) {
        ProjectEntity p = projectRepository.findByProjectKey(projectKey).orElseThrow();
        p.setStatus(ProjectStatus.ARCHIVED);
        p.setArchivedAt(Instant.now());
        p.setArchivedBy("test");
        projectRepository.saveAndFlush(p);
    }

    @Test
    @DisplayName("보관된 프로젝트는 역할이 조회되지 않는다")
    void roleOfReturnsEmptyForArchivedProject() {
        assertThat(service.roleOf(op1Id, "sample-service")).contains(ProjectRole.OPERATOR);
        archive("sample-service");
        assertThat(service.roleOf(op1Id, "sample-service")).isEmpty();
        assertThat(service.rolesOf(op1Id)).doesNotContainKey("sample-service");
        assertThat(service.operatorProjectKeys(op1Id)).isEmpty();
        assertThat(service.isOperatorAnywhere(op1Id)).isFalse();
    }

    @Test
    @DisplayName("projectKey는 대소문자를 구분하고 미존재 프로젝트는 empty")
    void roleOfIsCaseSensitiveAndEmptyForUnknown() {
        assertThat(service.roleOf(op1Id, "SAMPLE-SERVICE")).isEmpty();
        assertThat(service.roleOf(op1Id, "no-such")).isEmpty();
        assertThat(service.roleOf(op1Id, null)).isEmpty();
    }

    @Test
    @DisplayName("OPERATOR 조회 메서드")
    void operatorQueries() {
        assertThat(service.isOperatorAnywhere(op1Id)).isTrue();
        assertThat(service.isOperatorAnywhere(viewer1Id)).isFalse();
        assertThat(service.operatorProjectKeys(op1Id)).containsExactly("sample-service");
        assertThat(service.rolesOf(viewer1Id)).containsEntry("sample-service", ProjectRole.VIEWER);
    }
}
