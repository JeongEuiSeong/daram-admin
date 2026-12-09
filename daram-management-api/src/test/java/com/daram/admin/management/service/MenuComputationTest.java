package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.GroupMenuEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.repository.GroupMenuRepository;
import com.daram.admin.management.repository.MenuRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class MenuComputationTest {

    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;
    @Autowired
    private MenuRepository menuRepository;
    @Autowired
    private GroupMenuRepository groupMenuRepository;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionFixtures fixtures;

    private List<String> menuCodes(String username) {
        UserEntity user = userRepository.findByUsername(username).orElseThrow();
        return authService.getMenusForUser(user).stream().map(AuthDto.MenuPermissionDto::getMenuCode).toList();
    }

    @Test
    @DisplayName("VIEWER 전용 사용자: 프로젝트 범위 메뉴(SECRETS 포함) 읽기, USER_MANAGEMENT·AUDIT_LOGS 없음")
    void viewerOnlyMenus() {
        List<String> codes = menuCodes("viewer1");
        assertThat(codes).contains("DASHBOARD", "SECRETS", "SYSTEM_API", "FEATURE_FLAGS", "MONITORING")
                .doesNotContain("USER_MANAGEMENT", "AUDIT_LOGS", "PROJECT_MANAGEMENT");
        UserEntity viewer = userRepository.findByUsername("viewer1").orElseThrow();
        assertThat(authService.getMenusForUser(viewer)).allMatch(m -> m.isCanRead() && !m.isCanWrite());
    }

    @Test
    @DisplayName("OPERATOR: USER_MANAGEMENT 포함, canWrite 힌트 true, 감사 로그 없음")
    void operatorMenus() {
        List<String> codes = menuCodes("operator1");
        assertThat(codes).contains("SECRETS", "USER_MANAGEMENT").doesNotContain("AUDIT_LOGS", "PROJECT_MANAGEMENT");
        UserEntity op = userRepository.findByUsername("operator1").orElseThrow();
        assertThat(authService.getMenusForUser(op)).allMatch(AuthDto.MenuPermissionDto::isCanWrite);
    }

    @Test
    @DisplayName("멤버십 0개: 메뉴 없음")
    void noMembershipNoMenus() {
        userRepository.save(UserEntity.builder().username("nobody").passwordHash("x").email("n@daram.local")
                .role(RoleType.OPERATOR).groupId(2L).build());
        assertThat(menuCodes("nobody")).isEmpty();
    }

    @Test
    @DisplayName("SUPER_ADMIN: 전체 메뉴 + PROJECT_MANAGEMENT + AUDIT_LOGS")
    void superAdminMenus() {
        assertThat(menuCodes("admin")).contains("PROJECT_MANAGEMENT", "AUDIT_LOGS", "USER_MANAGEMENT", "SECRETS");
    }

    @Test
    @DisplayName("승격 후 같은 세션으로 /session 재호출 시 projectRoles·메뉴 즉시 반영")
    void sessionRecomputesAfterPromotion() throws Exception {
        MockHttpSession session = fixtures.loginAs("viewer1");
        mvc.perform(get("/api/v1/auth/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectRoles.sample-service").value("VIEWER"))
                .andExpect(jsonPath("$.allowedMenus[?(@.menuCode == 'USER_MANAGEMENT')]").isEmpty());

        Long viewerId = userRepository.findByUsername("viewer1").orElseThrow().getId();
        ProjectMemberEntity m = memberRepository.findByProjectKeyAndUserId("sample-service", viewerId).orElseThrow();
        m.setProjectRole(ProjectRole.OPERATOR);
        memberRepository.saveAndFlush(m);

        mvc.perform(get("/api/v1/auth/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectRoles.sample-service").value("OPERATOR"))
                .andExpect(jsonPath("$.allowedMenus[?(@.menuCode == 'USER_MANAGEMENT')]").isNotEmpty());
        AuthDto.LoginSuccessResponse cached = (AuthDto.LoginSuccessResponse) session.getAttribute(AuthService.SESSION_USER_KEY);
        assertThat(cached.getProjectRoles()).containsEntry("sample-service", ProjectRole.OPERATOR);
    }

    @Test
    @DisplayName("V6 메뉴 부수효과: PROJECT_MANAGEMENT는 그룹 1 전용, AUDIT_LOGS는 그룹 2/3에서 제거, 멤버 API 패턴 추가")
    void v6MenuSideEffects() {
        assertThat(menuRepository.findByMenuCode("PROJECT_MANAGEMENT")).isPresent();
        assertThat(groupMenuRepository.findAll().stream()
                .filter(gm -> gm.getMenuCode().equals("PROJECT_MANAGEMENT"))
                .map(GroupMenuEntity::getGroupId)).containsExactly(1L);
        assertThat(groupMenuRepository.findByGroupIdAndMenuCode(1L, "AUDIT_LOGS")).isPresent();
        assertThat(groupMenuRepository.findByGroupIdAndMenuCode(2L, "AUDIT_LOGS")).isEmpty();
        assertThat(groupMenuRepository.findByGroupIdAndMenuCode(3L, "AUDIT_LOGS")).isEmpty();
        assertThat(menuRepository.findByMenuCode("USER_MANAGEMENT").orElseThrow().getApiPatterns())
                .contains("/api/v1/projects/*/members/**");
    }
}
