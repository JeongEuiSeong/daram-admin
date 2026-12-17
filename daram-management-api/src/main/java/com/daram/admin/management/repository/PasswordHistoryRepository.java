package com.daram.admin.management.repository;

import com.daram.admin.management.domain.PasswordHistoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PasswordHistoryRepository extends JpaRepository<PasswordHistoryEntity, Long> {
    List<PasswordHistoryEntity> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);
    long countByUserId(Long userId);
}
