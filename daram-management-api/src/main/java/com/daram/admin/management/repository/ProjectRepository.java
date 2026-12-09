package com.daram.admin.management.repository;

import com.daram.admin.management.domain.ProjectEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.daram.admin.management.domain.ProjectStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProjectRepository extends JpaRepository<ProjectEntity, Long> {
    Optional<ProjectEntity> findByProjectKey(String projectKey);
    boolean existsByProjectKey(String projectKey);
    List<ProjectEntity> findByProjectKeyIn(Collection<String> keys);
    List<ProjectEntity> findByStatus(ProjectStatus status);

    /** 프로젝트 행 쓰기 잠금: 같은 프로젝트의 멤버 변경을 직렬화한다(동시 상호 강등으로 OPERATOR 0명 방지). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProjectEntity p where p.projectKey = :projectKey")
    Optional<ProjectEntity> findByProjectKeyForUpdate(@Param("projectKey") String projectKey);
}
