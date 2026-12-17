package com.daram.admin.management.security;

import com.daram.admin.management.domain.UserEntity;
import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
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

import java.net.URI;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 임시 비밀번호로 로그인한 세션은 비밀번호 변경 외에는 아무것도 할 수 없다. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class PasswordChangeRequiredTest {

    @Autowired private MockMvc mvc;
    @Autowired private SessionFixtures fixtures;
    @Autowired private UserRepository userRepository;

    private MockHttpSession mustChangeSession(String username) {
        UserEntity user = userRepository.findByUsername(username).orElseThrow();
        user.setMustChangePassword(true);
        userRepository.saveAndFlush(user);
        return fixtures.loginAs(username);
    }

    @Test
    @DisplayName("강제 변경 중에는 일반 API 가 403 PASSWORD_CHANGE_REQUIRED (최고 관리자도 동일)")
    void otherApisBlocked() throws Exception {
        mvc.perform(get("/api/v1/projects").session(mustChangeSession("admin")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(get("/api/v1/projects").session(mustChangeSession("operator1")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    @DisplayName("강제 변경 중에도 내 정보·비밀번호 변경·세션·로그아웃은 쓸 수 있다")
    void passwordChangePathsAllowed() throws Exception {
        MockHttpSession session = mustChangeSession("operator1");
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/session").session(session)).andExpect(status().isOk());
        // 현재 비밀번호가 틀려 400 이지만 인터셉터는 통과한다
        mvc.perform(post("/api/v1/auth/me/password").session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"Wrong1!\",\"newPassword\":\"FreshSecret2026!#\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/me/otp/start").session(session)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("허용 판정은 다른 검사처럼 매칭된 핸들러 패턴 기준: 인코딩만 다른 비밀번호 변경 주소도 통과")
    void allowlistUsesHandlerPattern() throws Exception {
        MockHttpSession session = mustChangeSession("operator1");
        // %77 = 'w'. 같은 비밀번호 변경 핸들러로 가지만 원본 주소 문자열은 허용 목록과 다르다
        mvc.perform(post(URI.create("/api/v1/auth/me/pass%77ord")).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"Wrong1!\",\"newPassword\":\"FreshSecret2026!#\"}"))
                .andExpect(status().isBadRequest());
        // 인코딩된 다른 경로는 여전히 막힌다
        mvc.perform(get(URI.create("/api/v1/pro%6Aects")).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
    }
}
