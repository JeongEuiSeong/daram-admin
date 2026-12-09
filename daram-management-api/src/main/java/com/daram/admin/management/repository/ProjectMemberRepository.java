package com.daram.admin.management.repository;

import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProjectMemberRepository extends JpaRepository<ProjectMemberEntity, Long> {
    Optional<ProjectMemberEntity> findByProjectKeyAndUserId(String projectKey, Long userId);
    List<ProjectMemberEntity> findByUserId(Long userId);
    List<ProjectMemberEntity> findByProjectKey(String projectKey);
    long countByProjectKeyAndProjectRole(String projectKey, ProjectRole role);
    long countByProjectKey(String projectKey);
    void deleteByProjectKey(String projectKey);
}
