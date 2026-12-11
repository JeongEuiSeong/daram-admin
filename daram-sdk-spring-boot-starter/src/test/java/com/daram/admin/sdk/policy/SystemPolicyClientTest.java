package com.daram.admin.sdk.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.SystemPolicyModel;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import com.daram.admin.sdk.config.DaramSdkProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SystemPolicyClientTest {

    record Cfg(int a) {}

    LocalSnapshotStore store;
    ObjectMapper mapper;

    @BeforeEach
    void setUp(@TempDir Path dir) {
        DaramSdkProperties props = new DaramSdkProperties();
        props.setLocalCacheDir(dir.toString());
        props.setProjectKey("p");
        props.setEnvType(EnvironmentType.DEV);
        mapper = spy(new ObjectMapper().findAndRegisterModules());
        store = new LocalSnapshotStore(props, mapper);
    }

    SystemPolicyModel pol(String key, String current, String def) {
        return SystemPolicyModel.builder().policyKey(key).currentValue(current).defaultValue(def).build();
    }

    void load(long version, SystemPolicyModel... policies) {
        store.update(ConfigurationSnapshot.builder().projectId("p").environment(EnvironmentType.DEV)
                .version(version).systemPolicies(new ArrayList<>(List.of(policies))).build());
    }

    int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) n++;
        return n;
    }

    @Test
    void getReturnsCurrentValueThenSnapshotDefaultThenCodeFallback() {
        load(1, pol("A", "5", "9"), pol("B", null, "6"));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        assertThat(c.get(DaramPolicy.ofInt("A", 1))).isEqualTo(5);
        assertThat(c.get(DaramPolicy.ofInt("B", 1))).isEqualTo(6);
        assertThat(c.get(DaramPolicy.ofInt("C", 1))).isEqualTo(1);
    }

    @Test
    void resolutionIsCachedPerSnapshotVersion() throws Exception {
        load(1, pol("J", "{\"a\":1}", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        DaramPolicy<Cfg> p = DaramPolicy.ofJson("J", Cfg.class, new Cfg(0));
        assertThat(c.get(p)).isEqualTo(new Cfg(1));
        assertThat(c.get(p)).isEqualTo(new Cfg(1));
        verify(mapper, times(1)).readValue(anyString(), org.mockito.ArgumentMatchers.<Class<Cfg>>any());
        load(2, pol("J", "{\"a\":2}", null));
        assertThat(c.get(p)).isEqualTo(new Cfg(2));
        verify(mapper, times(2)).readValue(anyString(), org.mockito.ArgumentMatchers.<Class<Cfg>>any());
    }

    @Test
    void differentDeclarationSameKeyIsNotServedFromCache() {
        load(1, pol("K", "50", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        assertThat(c.get(DaramPolicy.ofInt("K", 1))).isEqualTo(50);
        assertThat(c.get(DaramPolicy.ofInt("K", 1).range(1, 10))).isEqualTo(1);
    }

    @Test
    void invalidValueWarnsOncePerSnapshotVersion(CapturedOutput out) {
        load(1, pol("K", "abc", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        DaramPolicy<Integer> p = DaramPolicy.ofInt("K", 7);
        for (int i = 0; i < 3; i++) assertThat(c.get(p)).isEqualTo(7);
        assertThat(count(out.getAll(), "[Daram 정책] K 값을 쓸 수 없어 코드 기본값 사용 (사유: INVALID)")).isEqualTo(1);
        assertThat(out.getAll()).doesNotContain("abc");
        load(2, pol("K", "abc", null));
        c.get(p);
        c.get(p);
        assertThat(count(out.getAll(), "[Daram 정책] K 값을 쓸 수 없어")).isEqualTo(2);
        assertThat(out.getAll()).doesNotContain("abc");
    }

    @Test
    void droppedElementsWarnOncePerVersionWithoutValues(CapturedOutput out) {
        load(1, pol("L", "http://a, bad/x", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        DaramPolicy<List<String>> p = DaramPolicy.ofStringList("L", List.of("http://d")).elementPattern("^https?://[^/\\s]+$");
        c.get(p);
        c.get(p);
        assertThat(count(out.getAll(), "[Daram 정책] L")).isEqualTo(1);
        assertThat(out.getAll()).doesNotContain("bad/x");
    }

    @Test
    void catalogConflictAcrossCatalogsFailsFast() {
        DaramPolicyCatalog a = DaramPolicyCatalog.of(DaramPolicy.ofInt("K", 1));
        DaramPolicyCatalog b = DaramPolicyCatalog.of(DaramPolicy.ofInt("K", 2));
        assertThatThrownBy(() -> new SystemPolicyClient(store, mapper, List.of(a, b)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("K");
    }

    @Test
    void conflictWithinCatalogFails() {
        assertThatThrownBy(() -> DaramPolicyCatalog.of(DaramPolicy.ofInt("K", 1), DaramPolicy.ofInt("K", 2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void duplicateIdenticalDeclarationIsAllowed() {
        DaramPolicyCatalog a = DaramPolicyCatalog.of(DaramPolicy.ofInt("K", 1));
        DaramPolicyCatalog b = DaramPolicyCatalog.of(DaramPolicy.ofInt("K", 1));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper, List.of(a, b));
        assertThat(c.declaredKeys()).containsExactly("K");
    }

    @Test
    @SuppressWarnings("deprecation")
    void deprecatedReadOfUndeclaredKeyWarnsOnceAndIsReported(CapturedOutput out) {
        load(1, pol("X", "oops", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        assertThat(c.getInt("X", 1)).isEqualTo(1);
        assertThat(c.getInt("X", 1)).isEqualTo(1);
        assertThat(count(out.getAll(), "[Daram 정책] 미선언 정책 읽기: X — DaramPolicy로 선언하세요")).isEqualTo(1);
        assertThat(c.report().undeclaredReads()).containsExactly("X");
    }

    @Test
    @SuppressWarnings("deprecation")
    void deprecatedReadOfDeclaredKeyDoesNotWarn(CapturedOutput out) {
        load(1, pol("X", "4", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper,
                List.of(DaramPolicyCatalog.of(DaramPolicy.ofInt("X", 1))));
        assertThat(c.getInt("X", 1)).isEqualTo(4);
        assertThat(out.getAll()).doesNotContain("미선언 정책 읽기");
        assertThat(c.report().undeclaredReads()).isEmpty();
    }

    @Test
    void reportListsMissingAndFallback() {
        load(3, pol("A", "5", null), pol("C", "abc", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper, List.of(DaramPolicyCatalog.of(
                DaramPolicy.ofInt("A", 1), DaramPolicy.ofInt("B", 1), DaramPolicy.ofInt("C", 1))));
        PolicyReport r = c.report();
        assertThat(r.snapshotVersion()).isEqualTo(3L);
        assertThat(r.declaredKeys()).containsExactly("A", "B", "C");
        assertThat(r.missingInSnapshot()).containsExactly("B");
        assertThat(r.usingFallback()).containsExactly("B", "C");
    }

    @Test
    @SuppressWarnings("deprecation")
    void deprecatedGetJsonParseFailureLogsExceptionTypeOnly(CapturedOutput out) {
        load(1, pol("J", "{\"a\": \"secretfragmentxyz\"}", null));
        SystemPolicyClient c = new SystemPolicyClient(store, mapper);
        assertThat(c.getJson("J", Cfg.class, new Cfg(9))).isEqualTo(new Cfg(9));
        assertThat(out.getAll()).contains("Failed to parse JSON policy J")
                .doesNotContain("secretfragmentxyz");
    }
}
