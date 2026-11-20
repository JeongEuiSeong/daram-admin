package com.daram.admin.management.repository;

import com.daram.admin.management.domain.ApiCallPayloadEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface ApiCallPayloadRepository extends JpaRepository<ApiCallPayloadEntity, Long> {
    Optional<ApiCallPayloadEntity> findByRecordId(Long recordId);
    void deleteByCreatedAtBefore(Instant cutoff);
}
