package com.daram.admin.management.repository;

import com.daram.admin.management.domain.PageAccessLogEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PageAccessLogRepository extends JpaRepository<PageAccessLogEntity, Long> {
    Page<PageAccessLogEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<PageAccessLogEntity> findByUsernameOrderByCreatedAtDesc(String username, Pageable pageable);
}
