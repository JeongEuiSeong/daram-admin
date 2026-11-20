package com.daram.admin.management.repository;

import com.daram.admin.management.domain.MenuEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MenuRepository extends JpaRepository<MenuEntity, Long> {
    List<MenuEntity> findAllByOrderByOrderNoAsc();
    Optional<MenuEntity> findByMenuCode(String menuCode);
}
