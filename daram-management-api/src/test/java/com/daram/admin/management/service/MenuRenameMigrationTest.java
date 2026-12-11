package com.daram.admin.management.service;

import com.daram.admin.management.domain.MenuEntity;
import com.daram.admin.management.repository.MenuRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class MenuRenameMigrationTest {

    @Autowired
    private MenuRepository menuRepository;

    @Test
    @DisplayName("V10: 메뉴 표시 이름이 친화적인 이름으로 변경되어 있다")
    void menuNamesAreFriendly() {
        Map<String, String> names = menuRepository.findAll().stream()
                .collect(Collectors.toMap(MenuEntity::getMenuCode, MenuEntity::getMenuName));

        assertThat(names).containsEntry("DASHBOARD", "현황")
                .containsEntry("SYSTEM_API", "외부 연동")
                .containsEntry("DRAFT_PUBLISH", "설정 변경·배포")
                .containsEntry("SNAPSHOTS", "배포 이력·되돌리기")
                .containsEntry("FEATURE_FLAGS", "기능 켜기/끄기")
                .containsEntry("SYSTEM_POLICIES", "운영 설정값")
                .containsEntry("SECRETS", "보안 키")
                .containsEntry("BATCH_GOVERNANCE", "정기 작업")
                .containsEntry("MONITORING", "호출 기록")
                .containsEntry("TEST_CONSOLE", "연동 테스트")
                .containsEntry("AUDIT_LOGS", "작업 기록")
                .containsEntry("USER_MANAGEMENT", "사용자·권한")
                .containsEntry("PROJECT_MANAGEMENT", "프로젝트 관리");
    }
}
