package com.daram.admin.sdk.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.SystemPolicyModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.daram.admin.sdk.policy.DaramPolicy;
import com.daram.admin.sdk.policy.DaramPolicyCatalog;
import com.daram.admin.sdk.policy.PolicyReport;
import com.daram.admin.sdk.policy.SystemPolicyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HeartbeatPayloadTest {

    private static HeartbeatPayload of(SystemPolicyClient client) {
        return HeartbeatPayload.of("inst-1", "p", EnvironmentType.DEV, "10.0.0.1", 3L, client);
    }

    @Test
    void nullClientSendsEmptyLists() {
        HeartbeatPayload payload = of(null);
        assertThat(payload.declaredPolicyKeys()).isEmpty();
        assertThat(payload.fallbackPolicyKeys()).isEmpty();
    }

    @Test
    void fallbackExcludesMissingKeys() {
        SystemPolicyClient client = mock(SystemPolicyClient.class);
        when(client.report()).thenReturn(new PolicyReport(3L,
                List.of("A", "B", "C"), List.of("C"), List.of("B", "C"), List.of()));
        HeartbeatPayload payload = of(client);
        assertThat(payload.declaredPolicyKeys()).containsExactly("A", "B", "C");
        assertThat(payload.fallbackPolicyKeys()).containsExactly("B");
    }

    @Test
    void reportFailureOmitsBothLists() {
        SystemPolicyClient client = mock(SystemPolicyClient.class);
        when(client.report()).thenThrow(new RuntimeException("boom"));
        HeartbeatPayload payload = of(client);
        assertThat(payload.declaredPolicyKeys()).isNull();
        assertThat(payload.fallbackPolicyKeys()).isNull();
    }

    @Test
    void nullReportOmitsBothLists() {
        SystemPolicyClient client = mock(SystemPolicyClient.class);
        when(client.report()).thenReturn(null);
        HeartbeatPayload payload = of(client);
        assertThat(payload.declaredPolicyKeys()).isNull();
        assertThat(payload.fallbackPolicyKeys()).isNull();
    }

    @Test
    void listsAreSorted() {
        SystemPolicyClient client = mock(SystemPolicyClient.class);
        when(client.report()).thenReturn(new PolicyReport(3L,
                List.of("C", "A"), List.of(), List.of("C", "A"), List.of()));
        HeartbeatPayload payload = of(client);
        assertThat(payload.declaredPolicyKeys()).containsExactly("A", "C");
        assertThat(payload.fallbackPolicyKeys()).containsExactly("A", "C");
    }

    @Test
    void serializedJsonCarriesNoValues(@TempDir Path dir) throws Exception {
        DaramSdkProperties props = new DaramSdkProperties();
        props.setLocalCacheDir(dir.toString());
        props.setProjectKey("p");
        props.setEnvType(EnvironmentType.DEV);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        LocalSnapshotStore store = new LocalSnapshotStore(props, mapper);
        store.update(ConfigurationSnapshot.builder().projectId("p").environment(EnvironmentType.DEV).version(1L)
                .systemPolicies(new ArrayList<>(List.of(SystemPolicyModel.builder().policyKey("A")
                        .currentValue("secret-value").defaultValue("secret-value").build()))).build());
        SystemPolicyClient client = new SystemPolicyClient(store, mapper, List.of(
                DaramPolicyCatalog.of(DaramPolicy.ofString("A", "x"), DaramPolicy.ofString("B", "y"))));

        String json = mapper.writeValueAsString(of(client));

        assertThat(json).doesNotContain("secret-value")
                .contains("\"declaredPolicyKeys\"", "\"fallbackPolicyKeys\"");
    }
}
