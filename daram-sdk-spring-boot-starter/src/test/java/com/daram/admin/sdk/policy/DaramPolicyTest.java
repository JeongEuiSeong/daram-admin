package com.daram.admin.sdk.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.daram.admin.sdk.policy.PolicyResolution.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class DaramPolicyTest {

    record Cfg(int a) {}

    ObjectMapper m = new ObjectMapper();

    @Test void intParsesAndTrims() { assertThat(DaramPolicy.ofInt("K", 7).resolve(" 42 ", m)).isEqualTo(new PolicyResolution<>(42, false, Reason.OK, List.of())); }
    @Test void missingOrBlankUsesFallback() {
        assertThat(DaramPolicy.ofInt("K", 7).resolve(null, m).value()).isEqualTo(7);
        assertThat(DaramPolicy.ofInt("K", 7).resolve("  ", m).reason()).isEqualTo(Reason.MISSING); }
    @Test void unparsableIsInvalid() { var r = DaramPolicy.ofInt("K", 7).resolve("abc", m); assertThat(r.value()).isEqualTo(7); assertThat(r.usedFallback()).isTrue(); assertThat(r.reason()).isEqualTo(Reason.INVALID); }
    @Test void rangeIsInclusive() { var p = DaramPolicy.ofInt("K", 20).range(1, 1000);
        assertThat(p.resolve("1", m).value()).isEqualTo(1); assertThat(p.resolve("1000", m).value()).isEqualTo(1000);
        assertThat(p.resolve("0", m).reason()).isEqualTo(Reason.OUT_OF_RANGE); assertThat(p.resolve("1001", m).value()).isEqualTo(20); }
    @Test void rangeOnNonNumericThrows() { assertThatThrownBy(() -> DaramPolicy.ofString("K", "a").range(1, 2)).isInstanceOf(IllegalStateException.class); }
    @Test void elementPatternOnNonListThrows() { assertThatThrownBy(() -> DaramPolicy.ofInt("K", 1).elementPattern("x")).isInstanceOf(IllegalStateException.class); }
    @Test void booleanIsStrict() { assertThat(DaramPolicy.ofBoolean("K", false).resolve("TRUE", m).value()).isTrue(); assertThat(DaramPolicy.ofBoolean("K", false).resolve("yes", m).reason()).isEqualTo(Reason.INVALID); }
    @Test void enumIsCaseInsensitive() { assertThat(DaramPolicy.ofEnum("K", TimeUnit.class, TimeUnit.SECONDS).resolve("minutes", m).value()).isEqualTo(TimeUnit.MINUTES); }
    @Test void durationSeconds() { assertThat(DaramPolicy.ofDurationSeconds("K", Duration.ofSeconds(5)).resolve("90", m).value()).isEqualTo(Duration.ofSeconds(90)); }
    @Test void durationRange() { var p = DaramPolicy.ofDurationSeconds("K", Duration.ofSeconds(5)).range(1, 60);
        assertThat(p.resolve("61", m).reason()).isEqualTo(Reason.OUT_OF_RANGE); assertThat(p.resolve("60", m).reason()).isEqualTo(Reason.OK); }
    @Test void doubleRange() { var p = DaramPolicy.ofDouble("K", 0.5).range(0, 1);
        assertThat(p.resolve("1.0", m).value()).isEqualTo(1.0); assertThat(p.resolve("1.5", m).reason()).isEqualTo(Reason.OUT_OF_RANGE); }
    @Test void stringListDropsInvalidElements() { var p = DaramPolicy.ofStringList("K", List.of("http://d")).elementPattern("^https?://[^/\\s]+$");
        var r = p.resolve("http://a, bad/x ,https://b,", m);
        assertThat(r.value()).containsExactly("http://a", "https://b"); assertThat(r.usedFallback()).isFalse(); assertThat(r.droppedElements()).containsExactly("bad/x"); }
    @Test void stringListAllInvalidFallsBack() { var p = DaramPolicy.ofStringList("K", List.of("http://d")).elementPattern("^https?://[^/\\s]+$");
        var r = p.resolve("nope, x", m); assertThat(r.value()).containsExactly("http://d"); assertThat(r.reason()).isEqualTo(Reason.INVALID); }
    @Test void jsonParses() { assertThat(DaramPolicy.ofJson("K", Cfg.class, new Cfg(0)).resolve("{\"a\":3}", m).value()).isEqualTo(new Cfg(3)); }
    @Test void jsonInvalidFallsBack() { var r = DaramPolicy.ofJson("K", Cfg.class, new Cfg(0)).resolve("{bad", m); assertThat(r.value()).isEqualTo(new Cfg(0)); assertThat(r.reason()).isEqualTo(Reason.INVALID); }
    @Test void sameDeclarationComparesConstraints() {
        assertThat(DaramPolicy.ofInt("K", 1).range(0, 5).sameDeclaration(DaramPolicy.ofInt("K", 1).range(0, 5))).isTrue();
        assertThat(DaramPolicy.ofInt("K", 1).sameDeclaration(DaramPolicy.ofInt("K", 2))).isFalse();
        assertThat(DaramPolicy.ofInt("K", 1).range(0, 5).sameDeclaration(DaramPolicy.ofInt("K", 1).range(0, 6))).isFalse();
        assertThat(DaramPolicy.ofInt("K", 1).sameDeclaration(DaramPolicy.ofLong("K", 1L))).isFalse();
        assertThat(DaramPolicy.ofStringList("K", List.of("a")).elementPattern("a").sameDeclaration(DaramPolicy.ofStringList("K", List.of("a")).elementPattern("b"))).isFalse(); }
    @Test void blankKeyRejected() { assertThatThrownBy(() -> DaramPolicy.ofInt(" ", 1)).isInstanceOf(IllegalArgumentException.class); }
}
