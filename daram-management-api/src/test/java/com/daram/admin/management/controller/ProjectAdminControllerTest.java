package com.daram.admin.management.controller;

import com.daram.admin.management.domain.ProjectEntity;
import com.daram.admin.management.repository.ProjectRepository;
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

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class ProjectAdminControllerTest {

    @Autowired private MockMvc mvc;
    @Autowired private SessionFixtures fixtures;
    @Autowired private ProjectRepository projectRepository;

    @BeforeEach
    void setUp() {
        projectRepository.saveAndFlush(ProjectEntity.builder().projectKey("p-other").name("Other").build());
    }

    @Test
    @DisplayName("OPERATOR 는 /api/v1/admin/projects 접근 시 403")
    void operatorCannotCallAdminProjects() throws Exception {
        mvc.perform(get("/api/v1/admin/projects").session(fixtures.loginAs("operator1")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/projects").session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectKey\":\"p-x1\",\"name\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/admin/projects/sample-service").session(fixtures.loginAs("operator1"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmProjectKey\":\"sample-service\",\"otpCode\":\"000000\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("프로젝트 목록은 멤버십으로 필터링된다 (operator1 은 p-other 미포함, admin 은 전체)")
    void listProjectsFiltersByMembership() throws Exception {
        mvc.perform(get("/api/v1/projects").session(fixtures.loginAs("operator1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].projectKey", hasItem("sample-service")))
                .andExpect(jsonPath("$[*].projectKey", not(hasItem("p-other"))));
        mvc.perform(get("/api/v1/projects").session(fixtures.loginAs("admin")))
                .andExpect(jsonPath("$[*].projectKey", hasItem("p-other")));
        mvc.perform(get("/api/v1/projects/p-other").session(fixtures.loginAs("operator1")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("SUPER_ADMIN 생성/보관/복구/미리보기 흐름과 오류 매핑(400/409)")
    void superAdminLifecycleAndErrorMapping() throws Exception {
        var admin = fixtures.loginAs("admin");
        mvc.perform(post("/api/v1/admin/projects").session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectKey\":\"p-ctl\",\"name\":\"Ctl\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.projectKey").value("p-ctl"));
        mvc.perform(post("/api/v1/admin/projects").session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectKey\":\"BAD\",\"name\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/admin/projects/p-ctl/archive").session(admin)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/projects/p-ctl/deletion-preview").session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deletable").value(false));
        mvc.perform(delete("/api/v1/admin/projects/p-ctl").session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmProjectKey\":\"p-ctl\",\"otpCode\":\"000000\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/admin/projects/p-ctl/restore").session(admin)).andExpect(status().isOk());
    }
}
