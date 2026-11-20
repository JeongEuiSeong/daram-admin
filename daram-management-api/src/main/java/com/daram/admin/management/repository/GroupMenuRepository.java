package com.daram.admin.management.repository;

import com.daram.admin.management.domain.GroupMenuEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface GroupMenuRepository extends JpaRepository<GroupMenuEntity, Long> {
    List<GroupMenuEntity> findByGroupId(Long groupId);
    Optional<GroupMenuEntity> findByGroupIdAndMenuCode(Long groupId, String menuCode);
    void deleteByGroupId(Long groupId);
}
