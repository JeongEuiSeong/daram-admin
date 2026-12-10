package com.daram.admin.management.sdkauth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SdkClientAuthFilterUnavailableTest {

    @Autowired private MockMvc mvc;
    @MockBean private SdkKeyService keyService;

    @Test
    void keyStoreFailureIs503() throws Exception {
        when(keyService.authenticate(anyString())).thenThrow(new DataAccessResourceFailureException("db down"));
        mvc.perform(get("/api/v1/sync/version?projectKey=sample-service&envType=DEV")
                        .header("X-Daram-Client-Key", "dk_AbCdEfGh_0123456789abcdefghijklmnopqrstuv"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_UNAVAILABLE"));
    }
}
