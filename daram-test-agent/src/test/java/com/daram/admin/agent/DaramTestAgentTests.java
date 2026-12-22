package com.daram.admin.agent;

import com.daram.admin.agent.service.ConnectivityDiagnosticService;
import com.daram.admin.agent.service.ConnectivityDiagnosticService.DiagnosticResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "daram.agent.token=test-token-0123456789-0123456789-abc",
        "daram.agent.allowed-targets=*.invalid"})
class DaramTestAgentTests {

    @Autowired
    private ConnectivityDiagnosticService diagnosticService;

    @Test
    @DisplayName("유효하지 않은 호스트에 대해 진단 서비스가 안전하게 에러를 기록해야 한다")
    void diagnosticFailureHandling() {
        DiagnosticResult result = diagnosticService.diagnose("https://non-existent-domain-99999.invalid", 1000);
        assertThat(result.isOverallSuccess()).isFalse();
        assertThat(result.getErrorMessage()).isNotNull();
    }
}
