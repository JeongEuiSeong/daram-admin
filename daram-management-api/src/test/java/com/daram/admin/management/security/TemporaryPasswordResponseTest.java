package com.daram.admin.management.security;

import com.daram.admin.management.repository.UserRepository;
import com.daram.admin.management.support.SessionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 임시 비밀번호가 담긴 응답은 브라우저·프록시가 저장하지 않아야 한다. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(SessionFixtures.class)
class TemporaryPasswordResponseTest {

    @Autowired private MockMvc mvc;
    @Autowired private SessionFixtures fixtures;
    @Autowired private UserRepository userRepository;

    @Test
    @DisplayName("임시 비밀번호 응답에 Cache-Control: no-store 를 붙인다")
    void temporaryPasswordResponseIsNotCached() throws Exception {
        Long targetId = userRepository.findByUsername("operator1").orElseThrow().getId();
        mvc.perform(post("/api/v1/auth/users/" + targetId + "/reset-password").session(fixtures.loginAs("admin")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }
}
