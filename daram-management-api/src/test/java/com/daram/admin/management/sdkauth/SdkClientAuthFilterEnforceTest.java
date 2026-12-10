package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "daram.sdk-auth.mode=ENFORCE")
class SdkClientAuthFilterEnforceTest {

    private static final String VERSION = "/api/v1/sync/version?projectKey=sample-service&envType=DEV";

    @Autowired private MockMvc mvc;
    @Autowired private SdkKeyService keyService;

    @Test
    void noKeyIs401Required() throws Exception {
        mvc.perform(get(VERSION))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_REQUIRED"));
    }

    @Test
    void blankHeadersAreTreatedAsMissingAndRejected() throws Exception {
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", "   "))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_REQUIRED"));
        mvc.perform(get(VERSION).header("Authorization", "Bearer   "))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_REQUIRED"));
    }

    @Test
    void validKeyPasses() throws Exception {
        IssuedKey k = keyService.createClient("sample-service", EnvironmentType.DEV, "enf-client", "tester");
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", k.rawKey())).andExpect(status().isOk());
    }

    @Test
    void revokedKeyIs401() throws Exception {
        IssuedKey k = keyService.createClient("sample-service", EnvironmentType.DEV, "rev-client", "tester");
        keyService.revoke(k.clientId(), "tester");
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", k.rawKey()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_INVALID"));
    }

    @Test
    void adminPathsStillSessionBased() throws Exception {
        mvc.perform(get("/api/v1/projects"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }
}
