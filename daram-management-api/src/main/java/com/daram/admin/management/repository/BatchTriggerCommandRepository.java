package com.daram.admin.management.repository;

import com.daram.admin.common.enums.BatchCommandStatus;
import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.management.domain.BatchTriggerCommandEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface BatchTriggerCommandRepository extends JpaRepository<BatchTriggerCommandEntity, Long> {

    List<BatchTriggerCommandEntity> findByProjectKeyAndEnvTypeAndStatusOrderByCreatedAtAsc(
            String projectKey, EnvironmentType envType, BatchCommandStatus status);

    Optional<BatchTriggerCommandEntity> findByCommandId(String commandId);

    @Modifying
    @Query("UPDATE BatchTriggerCommandEntity c " +
           "SET c.status = com.daram.admin.common.enums.BatchCommandStatus.CLAIMED, " +
           "    c.claimedBy = :instanceId, c.claimedAt = :claimedAt " +
           "WHERE c.commandId = :commandId " +
           "  AND c.status = com.daram.admin.common.enums.BatchCommandStatus.PENDING")
    int claimCommandAtomically(@Param("commandId") String commandId,
                               @Param("instanceId") String instanceId,
                               @Param("claimedAt") Instant claimedAt);
}
