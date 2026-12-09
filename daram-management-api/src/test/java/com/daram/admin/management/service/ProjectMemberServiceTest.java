package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.dto.AuthDto;
import com.daram.admin.management.dto.ProjectMemberDto.MemberDto;
import com.daram.admin.management.dto.ProjectMemberDto.UserLookupDto;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.ProjectRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daram.admin.management.domain.ProjectRole.OPERATOR;
import static com.daram.admin.management.domain.ProjectRole.VIEWER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class ProjectMemberServiceTest {

    private static final String PW = "Qx7!mZr2026#Kt";

    @Autowired
    private ProjectMemberService memberService;
    @Autowired
    private AuthService authService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionFixtures fixtures;

    private Long op1;
    private Long viewer1;
    private Long lockedUser;
    private Long admin;
    private Long otherOnly;
    private Long shared;

    @BeforeEach
    void setUp() {
        op1 = id("operator1");
        viewer1 = id("viewer1");
        lockedUser = id("locked_user");
        admin = id("admin");
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("Other").build());
        otherOnly = userRepository.save(user("other_only", RoleType.VIEWER)).getId();
        shared = userRepository.save(user("shared_user", RoleType.OPERATOR)).getId();
        member("p-other", otherOnly, VIEWER);
        member("p-other", shared, OPERATOR);
        member("sample-service", shared, VIEWER);
    }

    @Test
    @DisplayName("운영자는 자기 운영 프로젝트에만 역할을 부여할 수 있다")
    void operatorCanGrantOwnProjectOnly() {
        MemberDto granted = memberService.upsert("sample-service", otherOnly, VIEWER, "operator1");
        assertThat(granted.role()).isEqualTo(VIEWER);
        assertThat(granted.username()).isEqualTo("other_only");
        assertThat(granted.grantedBy()).isEqualTo("operator1");
        assertThat(roleIn("sample-service", otherOnly)).contains(VIEWER);
        assertThat(auditCount("GRANT_PROJECT_ROLE")).isEqualTo(1);

        memberService.upsert("sample-service", otherOnly, OPERATOR, "operator1");
        assertThat(roleIn("sample-service", otherOnly)).contains(OPERATOR);
        assertThat(auditCount("CHANGE_PROJECT_ROLE")).isEqualTo(1);

        assertThatThrownBy(() -> memberService.upsert("p-other", viewer1, VIEWER, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(roleIn("p-other", viewer1)).isEmpty();
        assertThatThrownBy(() -> memberService.revoke("p-other", otherOnly, "operator1"))
                .isInstanceOf(SecurityException.class);
        // VIEWER는 자기 프로젝트에서도 멤버 관리 불가
        assertThatThrownBy(() -> memberService.upsert("sample-service", otherOnly, VIEWER, "viewer1"))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("운영자는 자기 자신의 역할을 바꾸거나 회수할 수 없다")
    void operatorCannotChangeSelf() {
        assertThatThrownBy(() -> memberService.upsert("sample-service", op1, VIEWER, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> memberService.revoke("sample-service", op1, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(roleIn("sample-service", op1)).contains(OPERATOR);
    }

    @Test
    @DisplayName("SUPER_ADMIN 계정은 누구도 멤버로 지정할 수 없다")
    void cannotTargetSuperAdmin() {
        assertThatThrownBy(() -> memberService.upsert("sample-service", admin, OPERATOR, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> memberService.upsert("sample-service", admin, OPERATOR, "admin"))
                .isInstanceOf(SecurityException.class);
        assertThat(memberRepository.findByUserId(admin)).isEmpty();
    }

    @Test
    @DisplayName("비 SUPER_ADMIN은 프로젝트의 마지막 OPERATOR를 없앨 수 없다 / SUPER_ADMIN은 가능")
    void cannotRemoveLastOperatorOfProject() {
        // sample-service OPERATOR: operator1, locked_user
        memberService.revoke("sample-service", lockedUser, "operator1");
        assertThat(roleIn("sample-service", lockedUser)).isEmpty();
        assertThat(auditCount("REVOKE_PROJECT_ROLE")).isEqualTo(1);
        // 남은 운영자는 operator1 자신뿐 → self 이므로 403
        assertThatThrownBy(() -> memberService.upsert("sample-service", op1, VIEWER, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(memberRepository.countByProjectKeyAndProjectRole("sample-service", OPERATOR)).isEqualTo(1);
        // SUPER_ADMIN은 마지막 운영자도 회수 가능
        memberService.revoke("sample-service", op1, "admin");
        assertThat(memberRepository.countByProjectKeyAndProjectRole("sample-service", OPERATOR)).isZero();
    }

    @Test
    @DisplayName("다른 프로젝트가 섞인 사용자 생성 요청은 전체 거부(부분 생성 없음)")
    void createUserWithForeignProjectRollsBackEntirely() {
        assertThatThrownBy(() -> authService.createUser(
                req("newbie", List.of(m("sample-service", VIEWER), m("p-other", VIEWER))), "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(userRepository.existsByUsername("newbie")).isFalse();
    }

    @Test
    @DisplayName("운영자의 사용자 생성은 멤버십 1개 이상 필수, superAdmin 플래그 불가")
    void operatorCreateUserRequiresMembership() {
        assertThatThrownBy(() -> authService.createUser(req("newbie", List.of()), "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> authService.createUser(req("newbie", null), "operator1"))
                .isInstanceOf(SecurityException.class);
        AuthDto.CreateUserRequest su = req("newbie", List.of(m("sample-service", VIEWER)));
        su.setSuperAdmin(true);
        assertThatThrownBy(() -> authService.createUser(su, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> authService.createUser(req("newbie", List.of(m("sample-service", VIEWER))), "viewer1"))
                .isInstanceOf(SecurityException.class);
        assertThat(userRepository.existsByUsername("newbie")).isFalse();
    }

    @Test
    @DisplayName("운영자의 사용자 생성: 멤버십과 함께 한 번에 저장, users.role/group_id 표시값")
    void operatorCreatesUserWithMemberships() {
        UserEntity created = authService.createUser(req("newbie", List.of(m("sample-service", VIEWER))), "operator1");
        assertThat(created.getRole()).isEqualTo(RoleType.VIEWER);
        assertThat(created.getGroupId()).isEqualTo(2L);
        assertThat(roleIn("sample-service", created.getId())).contains(VIEWER);

        UserEntity op = authService.createUser(req("newop", List.of(m("sample-service", OPERATOR))), "admin");
        assertThat(op.getRole()).isEqualTo(RoleType.OPERATOR);

        AuthDto.CreateUserRequest su = req("newsuper", null);
        su.setSuperAdmin(true);
        UserEntity sup = authService.createUser(su, "admin");
        assertThat(sup.getRole()).isEqualTo(RoleType.SUPER_ADMIN);
        assertThat(sup.getGroupId()).isEqualTo(1L);
        assertThat(memberRepository.findByUserId(sup.getId())).isEmpty();

        assertThatThrownBy(() -> authService.createUser(req("newbie", List.of(m("sample-service", VIEWER))), "operator1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("운영자 목록: 자기 운영 프로젝트 사용자만, 역할도 그 프로젝트 것만, SUPER_ADMIN 미노출")
    void operatorListSeesOnlyOwnProjectUsersAndRoles() {
        List<AuthDto.UserSummaryDto> list = authService.listUsers("operator1");
        List<String> names = list.stream().map(AuthDto.UserSummaryDto::getUsername).toList();
        assertThat(names).contains("operator1", "viewer1", "shared_user")
                .doesNotContain("other_only", "admin");
        AuthDto.UserSummaryDto sharedDto = list.stream().filter(u -> u.getUsername().equals("shared_user")).findFirst().orElseThrow();
        assertThat(sharedDto.getProjectRoles()).isEqualTo(Map.of("sample-service", VIEWER));

        List<AuthDto.UserSummaryDto> all = authService.listUsers("admin");
        assertThat(all.stream().map(AuthDto.UserSummaryDto::getUsername)).contains("admin", "other_only");
        AuthDto.UserSummaryDto sharedAll = all.stream().filter(u -> u.getUsername().equals("shared_user")).findFirst().orElseThrow();
        assertThat(sharedAll.getProjectRoles()).isEqualTo(Map.of("sample-service", VIEWER, "p-other", OPERATOR));
    }

    @Test
    @DisplayName("VIEWER 전용 사용자와 멤버십 0개 사용자는 사용자 목록 403")
    void viewerOrNoMembershipCannotListUsers() throws Exception {
        assertThatThrownBy(() -> authService.listUsers("viewer1")).isInstanceOf(SecurityException.class);
        userRepository.save(user("nobody", RoleType.VIEWER));
        assertThatThrownBy(() -> authService.listUsers("nobody")).isInstanceOf(SecurityException.class);

        mvc.perform(get("/api/v1/auth/users").session(fixtures.loginAs("viewer1"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/users").session(fixtures.loginAs("nobody"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/users").session(fixtures.loginAs("operator1"))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("아이디 정확 일치 검색은 {id, username}만, OPERATOR 필요, SUPER_ADMIN 비노출")
    void lookupReturnsOnlyIdAndUsername() throws Exception {
        Optional<UserLookupDto> found = memberService.findUserByExactUsername("sample-service", "other_only", "operator1");
        assertThat(found).contains(new UserLookupDto(otherOnly, "other_only"));
        assertThat(UserLookupDto.class.getRecordComponents()).hasSize(2);
        assertThat(memberService.findUserByExactUsername("sample-service", "other_", "operator1")).isEmpty();
        assertThat(memberService.findUserByExactUsername("sample-service", "admin", "operator1")).isEmpty();
        assertThatThrownBy(() -> memberService.findUserByExactUsername("sample-service", "other_only", "viewer1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> memberService.findUserByExactUsername("p-other", "other_only", "operator1"))
                .isInstanceOf(SecurityException.class);

        mvc.perform(get("/api/v1/projects/sample-service/members/lookup").param("username", "other_only")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(otherOnly))
                .andExpect(jsonPath("$.username").value("other_only"))
                .andExpect(jsonPath("$.email").doesNotExist());
        mvc.perform(get("/api/v1/projects/sample-service/members/lookup").param("username", "admin")
                        .session(fixtures.loginAs("operator1")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/projects/sample-service/members/lookup").param("username", "other_only")
                        .session(fixtures.loginAs("viewer1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("멤버 목록은 OPERATOR 또는 SUPER_ADMIN만 조회")
    void memberListRequiresOperator() throws Exception {
        List<MemberDto> members = memberService.list("sample-service", "operator1");
        assertThat(members).extracting(MemberDto::username).contains("operator1", "viewer1", "shared_user");
        assertThat(memberService.list("p-other", "admin")).extracting(MemberDto::username)
                .containsExactlyInAnyOrder("other_only", "shared_user");
        assertThatThrownBy(() -> memberService.list("sample-service", "viewer1")).isInstanceOf(SecurityException.class);

        mvc.perform(get("/api/v1/projects/sample-service/members").session(fixtures.loginAs("viewer1")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/projects/sample-service/members").session(fixtures.loginAs("operator1")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("멤버 API(HTTP): 운영자는 남의 프로젝트 403, 자기 자신 403, SUPER_ADMIN 대상 403")
    void memberEndpointsEnforceRules() throws Exception {
        mvc.perform(put("/api/v1/projects/p-other/members/" + viewer1).session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"OPERATOR\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/projects/sample-service/members/" + op1).session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/projects/sample-service/members/" + admin).session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"OPERATOR\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/projects/sample-service/members/" + otherOnly).session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"OPERATOR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("OPERATOR"));
    }

    // ---- helpers ----

    private Long id(String username) {
        return userRepository.findByUsername(username).orElseThrow().getId();
    }

    private static UserEntity user(String username, RoleType role) {
        return UserEntity.builder().username(username).passwordHash("x").email(username + "@daram.local")
                .role(role).groupId(2L).build();
    }

    private void member(String projectKey, Long userId, ProjectRole role) {
        memberRepository.saveAndFlush(ProjectMemberEntity.builder()
                .projectKey(projectKey).userId(userId).projectRole(role).grantedBy("test").build());
    }

    private Optional<ProjectRole> roleIn(String projectKey, Long userId) {
        return memberRepository.findByProjectKeyAndUserId(projectKey, userId).map(ProjectMemberEntity::getProjectRole);
    }

    private long auditCount(String action) {
        return auditLogRepository.findAll().stream().filter(a -> action.equals(a.getAction())).count();
    }

    private static AuthDto.CreateUserRequest req(String username, List<AuthDto.MembershipRequest> memberships) {
        AuthDto.CreateUserRequest r = new AuthDto.CreateUserRequest();
        r.setUsername(username);
        r.setPassword(PW);
        r.setEmail(username + "@daram.local");
        r.setMemberships(memberships);
        return r;
    }

    private static AuthDto.MembershipRequest m(String projectKey, ProjectRole role) {
        return new AuthDto.MembershipRequest(projectKey, role);
    }
}
