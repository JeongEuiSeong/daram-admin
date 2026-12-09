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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

import static com.daram.admin.management.domain.ProjectRole.OPERATOR;
import static com.daram.admin.management.domain.ProjectRole.VIEWER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
        MemberDto granted = memberService.add("sample-service", "other_only", VIEWER, "operator1");
        assertThat(granted.role()).isEqualTo(VIEWER);
        assertThat(granted.username()).isEqualTo("other_only");
        assertThat(granted.grantedBy()).isEqualTo("operator1");
        assertThat(roleIn("sample-service", otherOnly)).contains(VIEWER);
        assertThat(auditCount("GRANT_PROJECT_ROLE")).isEqualTo(1);

        // 운영자가 VIEWER 멤버를 VIEWER 로 두는 변경은 무변경(no-op) — OPERATOR 승격은 R12 로 거부(별도 테스트)
        memberService.changeRole("sample-service", otherOnly, VIEWER, "operator1");
        assertThat(roleIn("sample-service", otherOnly)).contains(VIEWER);
        // 이미 멤버면 추가는 409
        assertThatThrownBy(() -> memberService.add("sample-service", "other_only", VIEWER, "operator1"))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> memberService.add("p-other", "viewer1", VIEWER, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(roleIn("p-other", viewer1)).isEmpty();
        assertThatThrownBy(() -> memberService.revoke("p-other", otherOnly, "operator1"))
                .isInstanceOf(SecurityException.class);
        // VIEWER는 자기 프로젝트에서도 멤버 관리 불가
        assertThatThrownBy(() -> memberService.add("sample-service", "other_only", VIEWER, "viewer1"))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("운영자는 자기 자신을 추가·변경·회수할 수 없다 (404로 응답)")
    void operatorCannotChangeSelf() {
        assertThatThrownBy(() -> memberService.changeRole("sample-service", op1, VIEWER, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThatThrownBy(() -> memberService.revoke("sample-service", op1, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThatThrownBy(() -> memberService.add("sample-service", "operator1", VIEWER, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThat(roleIn("sample-service", op1)).contains(OPERATOR);
    }

    @Test
    @DisplayName("SUPER_ADMIN 계정은 누구도 멤버로 지정할 수 없다 (없는 사용자와 동일한 404)")
    void cannotTargetSuperAdmin() {
        assertThatThrownBy(() -> memberService.add("sample-service", "admin", VIEWER, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThatThrownBy(() -> memberService.add("sample-service", "admin", OPERATOR, "admin"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThatThrownBy(() -> memberService.changeRole("sample-service", admin, VIEWER, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThat(memberRepository.findByUserId(admin)).isEmpty();
    }

    @Test
    @DisplayName("변경·회수는 이 프로젝트의 기존 멤버만 대상: 다른 프로젝트 사용자 id는 404, 멤버십 생성 없음")
    void changeAndRevokeOnlyExistingMembers() {
        assertThatThrownBy(() -> memberService.changeRole("sample-service", otherOnly, VIEWER, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThatThrownBy(() -> memberService.revoke("sample-service", otherOnly, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThatThrownBy(() -> memberService.changeRole("sample-service", 999_999L, VIEWER, "operator1"))
                .isInstanceOf(NoSuchElementException.class).hasMessage(ProjectMemberService.TARGET_NOT_FOUND);
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();
        // SUPER_ADMIN도 PUT으로 신규 추가는 불가
        assertThatThrownBy(() -> memberService.changeRole("sample-service", otherOnly, VIEWER, "admin"))
                .isInstanceOf(NoSuchElementException.class);
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();
    }

    @Test
    @DisplayName("SUPER_ADMIN은 마지막 OPERATOR도 회수할 수 있다 (비 SUPER_ADMIN은 OPERATOR 대상 자체가 403)")
    void superAdminCanRemoveLastOperator() {
        // sample-service OPERATOR: operator1, locked_user
        memberService.revoke("sample-service", lockedUser, "admin");
        assertThat(roleIn("sample-service", lockedUser)).isEmpty();
        assertThat(auditCount("REVOKE_PROJECT_ROLE")).isEqualTo(1);
        memberService.revoke("sample-service", op1, "admin");
        assertThat(memberRepository.countByProjectKeyAndProjectRole("sample-service", OPERATOR)).isZero();
    }

    @Test
    @DisplayName("R12: 운영자가 OPERATOR 를 add 하면 403 (멤버십·대상 존재 여부와 무관)")
    void operatorCannotAddOperator() {
        assertThatThrownBy(() -> memberService.add("sample-service", "other_only", OPERATOR, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();
    }

    @Test
    @DisplayName("R12: 운영자는 VIEWER 를 OPERATOR 로 승격할 수 없다 (403)")
    void operatorCannotPromoteViewer() {
        memberService.add("sample-service", "other_only", VIEWER, "operator1");
        assertThatThrownBy(() -> memberService.changeRole("sample-service", otherOnly, OPERATOR, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(roleIn("sample-service", otherOnly)).contains(VIEWER);
    }

    @Test
    @DisplayName("R12: 운영자는 OPERATOR 멤버를 변경(강등)·회수할 수 없다 (403, 변화 없음)")
    void operatorCannotChangeOrRevokeOperator() {
        assertThatThrownBy(() -> memberService.changeRole("sample-service", lockedUser, VIEWER, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> memberService.revoke("sample-service", lockedUser, "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(roleIn("sample-service", lockedUser)).contains(OPERATOR);
        assertThat(auditCount("REVOKE_PROJECT_ROLE")).isZero();
        assertThat(auditCount("CHANGE_PROJECT_ROLE")).isZero();
    }

    @Test
    @DisplayName("R12: 운영자는 VIEWER 멤버를 회수할 수 있다")
    void operatorCanRevokeViewer() {
        memberService.add("sample-service", "other_only", VIEWER, "operator1");
        memberService.revoke("sample-service", otherOnly, "operator1");
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();
        assertThat(auditCount("REVOKE_PROJECT_ROLE")).isEqualTo(1);
    }

    @Test
    @DisplayName("R12: SUPER_ADMIN 은 OPERATOR 를 추가·승격·강등·회수할 수 있다")
    void superAdminManagesOperators() {
        assertThat(memberService.add("sample-service", "other_only", OPERATOR, "admin").role()).isEqualTo(OPERATOR);
        assertThat(memberService.changeRole("sample-service", otherOnly, VIEWER, "admin").role()).isEqualTo(VIEWER);
        assertThat(memberService.changeRole("sample-service", otherOnly, OPERATOR, "admin").role()).isEqualTo(OPERATOR);
        memberService.revoke("sample-service", otherOnly, "admin");
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();
    }

    @Test
    @DisplayName("R12: 운영자가 OPERATOR 멤버십이 포함된 사용자 생성 요청 시 403, 사용자 생성 없음")
    void operatorCreateUserWithOperatorMembershipRejected() {
        assertThatThrownBy(() -> authService.createUser(req("newbie", List.of(m("sample-service", OPERATOR))), "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> authService.createUser(
                req("newbie2", List.of(m("sample-service", VIEWER), m("sample-service", OPERATOR))), "operator1"))
                .isInstanceOf(SecurityException.class);
        assertThat(userRepository.existsByUsername("newbie")).isFalse();
        assertThat(userRepository.existsByUsername("newbie2")).isFalse();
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
    @DisplayName("보관(ARCHIVED) 프로젝트에는 SUPER_ADMIN 포함 누구도 멤버십을 지정해 사용자를 만들 수 없다")
    void createUserRejectsArchivedProject() {
        ProjectEntity archived = projectRepository.saveAndFlush(ProjectEntity.builder()
                .projectKey("p-arch").name("Archived").status(com.daram.admin.management.domain.ProjectStatus.ARCHIVED).build());
        assertThat(archived.getStatus()).isEqualTo(com.daram.admin.management.domain.ProjectStatus.ARCHIVED);
        assertThatThrownBy(() -> authService.createUser(req("newbie", List.of(m("p-arch", VIEWER))), "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(userRepository.existsByUsername("newbie")).isFalse();
    }

    @Test
    @DisplayName("R9: createUser 로 만든 사용자는 첫 로그인에서 REQUIRE_OTP_SETUP + QR 을 받는다")
    void createdUserEnrollsOtpAtFirstLogin() {
        UserEntity created = authService.createUser(req("newbie", List.of(m("sample-service", VIEWER))), "operator1");
        assertThat(created.getOtpSecret()).isNull();
        AuthDto.Step1Response res = authService.loginStep1(new AuthDto.LoginRequest("newbie", PW),
                new org.springframework.mock.web.MockHttpServletRequest());
        assertThat(res.getStep()).isEqualTo("REQUIRE_OTP_SETUP");
        assertThat(res.getQrCodeUrl()).isNotBlank();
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
        // 전역 role(OPERATOR — p-other 운영자임이 드러남) 대신 보이는 역할에서 파생, 계정 단위 필드 비노출
        assertThat(sharedDto.getRole()).isEqualTo(RoleType.VIEWER);
        assertThat(sharedDto.getFailedLoginAttempts()).isNull();
        assertThat(sharedDto.getLockedAt()).isNull();
        assertThat(sharedDto.getLastLoginAt()).isNull();
        assertThat(sharedDto.getPasswordChangedAt()).isNull();
        assertThat(sharedDto.getGroupId()).isNull();
        assertThat(sharedDto.getGroupName()).isNull();
        assertThat(sharedDto.getOtpEnabled()).isNull();
        AuthDto.UserSummaryDto opDto = list.stream().filter(u -> u.getUsername().equals("operator1")).findFirst().orElseThrow();
        assertThat(opDto.getRole()).isEqualTo(RoleType.OPERATOR);

        List<AuthDto.UserSummaryDto> all = authService.listUsers("admin");
        assertThat(all.stream().map(AuthDto.UserSummaryDto::getUsername)).contains("admin", "other_only");
        AuthDto.UserSummaryDto sharedAll = all.stream().filter(u -> u.getUsername().equals("shared_user")).findFirst().orElseThrow();
        assertThat(sharedAll.getProjectRoles()).isEqualTo(Map.of("sample-service", VIEWER, "p-other", OPERATOR));
        assertThat(sharedAll.getRole()).isEqualTo(RoleType.OPERATOR);
        assertThat(sharedAll.getFailedLoginAttempts()).isNotNull();
        assertThat(sharedAll.getGroupId()).isNotNull();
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
        MockHttpSession op = fixtures.loginAs("operator1");
        // 남의 프로젝트: 인터셉터 403
        mvc.perform(post("/api/v1/projects/p-other/members").session(op)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"viewer1\",\"role\":\"OPERATOR\"}"))
                .andExpect(status().isForbidden());

        // userId 순회 수집 차단: 다른 프로젝트에만 속한 사용자 id → 404, 본문에 아이디/이메일 없음, 멤버십 생성 없음
        String nonMemberPut = mvc.perform(put("/api/v1/projects/sample-service/members/" + otherOnly).session(op)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(nonMemberPut).doesNotContain("other_only").doesNotContain("@daram.local");
        String nonMemberDelete = mvc.perform(delete("/api/v1/projects/sample-service/members/" + otherOnly).session(op))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();

        // SUPER_ADMIN id · 없는 id · 자기 자신 → 동일한 404 본문
        String superPut = mvc.perform(put("/api/v1/projects/sample-service/members/" + admin).session(op)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String missingPut = mvc.perform(put("/api/v1/projects/sample-service/members/999999").session(op)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String selfPut = mvc.perform(put("/api/v1/projects/sample-service/members/" + op1).session(op)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(List.of(superPut, missingPut, selfPut, nonMemberPut, nonMemberDelete)).containsOnly(superPut);

        // POST(아이디): 없는 아이디 · SUPER_ADMIN · 자기 자신 → 동일한 404 본문
        String missingPost = postMember(op, "no_such_user").andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String superPost = postMember(op, "admin").andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String selfPost = postMember(op, "operator1").andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        assertThat(List.of(superPost, selfPost)).containsOnly(missingPost);
        assertThat(missingPost).isEqualTo(superPut);

        // 실제 사용자 아이디로 추가 → 멤버십 생성, 이후 PUT으로 역할 변경 가능
        postMember(op, "other_only").andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("other_only"))
                .andExpect(jsonPath("$.role").value("VIEWER"));
        assertThat(roleIn("sample-service", otherOnly)).contains(VIEWER);
        mvc.perform(put("/api/v1/projects/sample-service/members/" + otherOnly).session(op)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"OPERATOR\"}"))
                .andExpect(status().isForbidden());
        assertThat(roleIn("sample-service", otherOnly)).contains(VIEWER);
        mvc.perform(delete("/api/v1/projects/sample-service/members/" + otherOnly).session(op))
                .andExpect(status().isOk());
        assertThat(roleIn("sample-service", otherOnly)).isEmpty();
    }

    private org.springframework.test.web.servlet.ResultActions postMember(MockHttpSession session, String username)
            throws Exception {
        return mvc.perform(post("/api/v1/projects/sample-service/members").session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"role\":\"VIEWER\"}"));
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
