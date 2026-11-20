package com.daram.admin.management.repository;

import com.daram.admin.management.domain.ProjectEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ProjectRepository extends JpaRepository<ProjectEntity, Long> {
    Optional<ProjectEntity> findByProjectKey(String projectKey);
    boolean existsByProjectKey(String projectKey);
}
