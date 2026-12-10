package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** PERMISSIVE 모드: 키가 없으면 통과, 키가 있으면 반드시 유효해야 한다. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "daram.sdk-auth.mode=PERMISSIVE")
class SdkClientAuthFilterTest {

    private static final String VERSION = "/api/v1/sync/version?projectKey=sample-service&envType=DEV";
    private static final String FAKE_SECRET = "0123456789abcdefghijklmnopqrstuv";
    private static final String FAKE = "dk_AbCdEfGh_" + FAKE_SECRET;

    @Autowired private MockMvc mvc;
    @Autowired private SdkKeyService keyService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void noKeyPasses() throws Exception {
        mvc.perform(get(VERSION)).andExpect(status().isOk());
    }

    @Test
    void invalidKeyIs401() throws Exception {
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", FAKE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_INVALID"));
    }

    @Test
    void validKeyPassesViaHeaderAndBearer() throws Exception {
        IssuedKey k = keyService.createClient("sample-service", EnvironmentType.DEV, "perm-client", "tester");
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", k.rawKey())).andExpect(status().isOk());
        mvc.perform(get(VERSION).header("Authorization", "Bearer " + k.rawKey())).andExpect(status().isOk());
    }

    @Test
    void bearerHeaderAccepted_invalidBearerIs401() throws Exception {
        mvc.perform(get(VERSION).header("Authorization", "Bearer " + FAKE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SDK_AUTH_INVALID"));
    }

    @Test
    void customHeaderTakesPrecedenceOverBearer() throws Exception {
        IssuedKey k = keyService.createClient("sample-service", EnvironmentType.DEV, "prec-client", "tester");
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", FAKE)
                        .header("Authorization", "Bearer " + k.rawKey()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void blankHeaderIsTreatedAsMissing() throws Exception {
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", "   ")).andExpect(status().isOk());
        mvc.perform(get(VERSION).header("Authorization", "Bearer   ")).andExpect(status().isOk());
    }

    @Test
    void rawKeyNeverLogged(CapturedOutput output) throws Exception {
        mvc.perform(get(VERSION).header("X-Daram-Client-Key", FAKE)
                        .with(r -> { r.setRemoteAddr("10.9.9.1"); return r; }))
                .andExpect(status().isUnauthorized());
        assertThat(output.getAll()).doesNotContain(FAKE_SECRET);
        List<String> audits = jdbc.queryForList(
                "SELECT COALESCE(detail_json,'') || '|' || operator FROM audit_logs WHERE action = 'SDK_AUTH_FAILED'",
                String.class);
        assertThat(audits).isNotEmpty();
        assertThat(audits).allSatisfy(a -> assertThat(a).doesNotContain(FAKE_SECRET));
        assertThat(audits).anySatisfy(a -> assertThat(a).endsWith("|sdk:anonymous"));
    }

    @Test
    void adminPathsUnaffected() throws Exception {
        // 필터가 관여하지 않으므로 기존 세션 규칙(미인증 401, error=UNAUTHORIZED)이 그대로 적용된다.
        mvc.perform(get("/api/v1/projects").header("X-Daram-Client-Key", FAKE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }
}
