package com.daram.admin.management.service;

import com.daram.admin.common.enums.RoleType;
import com.daram.admin.management.domain.AuditLogEntity;
import com.daram.admin.management.domain.ProjectMemberEntity;
import com.daram.admin.management.domain.ProjectRole;
import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.AuditLogRepository;
import com.daram.admin.management.repository.ProjectMemberRepository;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 승인 규칙(A안): 같은 프로젝트 OPERATOR 중 요청자가 아닌 사람 또는 SUPER_ADMIN. 요청자 본인은 예외 없이 금지. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class ApprovalRuleTest {

    private static final String BASE = "/api/v1/configs/sample-service/DEV";
    private static final String DRAFT_JSON =
            "{\"externalSystems\":[{\"systemId\":\"s1\",\"baseUrl\":\"https://example.com\"}]}";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionFixtures fixtures;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProjectMemberRepository memberRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;

    @BeforeEach
    void setUp() throws Exception {
        UserEntity op2 = userRepository.saveAndFlush(UserEntity.builder()
                .username("op2").passwordHash("x").email("op2@example.com").role(RoleType.OPERATOR).build());
        memberRepository.saveAndFlush(ProjectMemberEntity.builder()
                .projectKey("sample-service").userId(op2.getId())
                .projectRole(ProjectRole.OPERATOR).grantedBy("test").build());

        // operator1이 초안 저장 -> 검증 -> 승인 요청
        mvc.perform(post(BASE + "/draft").session(fixtures.loginAs("operator1"))
                .contentType("application/json").content(DRAFT_JSON)).andExpect(status().isOk());
        mvc.perform(post(BASE + "/validate").session(fixtures.loginAs("operator1"))).andExpect(status().isOk());
        mvc.perform(post(BASE + "/request-approval").session(fixtures.loginAs("operator1"))).andExpect(status().isOk());
    }

    private ResultActions approveAs(String username) throws Exception {
        return mvc.perform(post(BASE + "/approve").session(fixtures.loginAs(username)));
    }

    @Test
    @DisplayName("요청자 본인은 승인할 수 없다")
    void requesterCannotApproveOwnDraft() throws Exception {
        approveAs("operator1").andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("같은 프로젝트의 다른 OPERATOR는 승인할 수 있다")
    void otherOperatorOfSameProjectCanApprove() throws Exception {
        approveAs("op2").andExpect(status().isOk());
    }

    @Test
    @DisplayName("VIEWER는 승인할 수 없다")
    void viewerCannotApprove() throws Exception {
        approveAs("viewer1").andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("SUPER_ADMIN은 (요청자가 아니면) 승인할 수 있다")
    void superAdminCanApprove() throws Exception {
        approveAs("admin").andExpect(status().isOk());
    }

    @Test
    @DisplayName("X-Operator 헤더를 위조해도 세션 사용자로만 판단한다")
    void forgedXOperatorHeaderIsIgnored() throws Exception {
        mvc.perform(post(BASE + "/approve").session(fixtures.loginAs("operator1")).header("X-Operator", "someone-else"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("요청자(SUPER_ADMIN 포함)는 반려도 할 수 없고, 다른 OPERATOR는 반려할 수 있다")
    void rejectFollowsSameRule() throws Exception {
        mvc.perform(post(BASE + "/reject").session(fixtures.loginAs("operator1"))
                .contentType("application/json").content("{\"reason\":\"r\"}")).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/reject").session(fixtures.loginAs("op2"))
                .contentType("application/json").content("{\"reason\":\"r\"}")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("감사 로그에는 세션 사용자명이 기록된다 (X-Operator 무시)")
    void auditLogRecordsSessionUsername() throws Exception {
        mvc.perform(post(BASE + "/approve").session(fixtures.loginAs("admin")).header("X-Operator", "forged"))
                .andExpect(status().isOk());
        AuditLogEntity latest = auditLogRepository.findAll().stream()
                .filter(l -> "APPROVE_DRAFT".equals(l.getAction()))
                .reduce((a, b) -> b).orElseThrow();
        assertThat(latest.getOperator()).isEqualTo("admin");
    }
}
