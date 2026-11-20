package com.daram.admin.management.repository;

import com.daram.admin.management.domain.TestJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TestJobRepository extends JpaRepository<TestJobEntity, Long> {
    Optional<TestJobEntity> findByJobId(String jobId);
    List<TestJobEntity> findByStatusOrderByCreatedAtAsc(String status);
}
