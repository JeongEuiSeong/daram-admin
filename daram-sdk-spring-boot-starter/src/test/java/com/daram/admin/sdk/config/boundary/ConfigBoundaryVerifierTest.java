package com.daram.admin.sdk.config.boundary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.daram.admin.sdk.config.DaramAutoConfiguration;
import com.daram.admin.sdk.config.DaramSdkProperties;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.boot.origin.TextResourceOrigin;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

@ExtendWith(OutputCaptureExtension.class)
class ConfigBoundaryVerifierTest {

    private static final String CLASSPATH_YML_NAME =
            "Config resource 'class path resource [application.yml]' via location 'optional:classpath:/'";
    private static final String EXTERNAL_YML_NAME =
            "Config resource 'file [/config/application.yml]' via location 'optional:file:/config/'";
    private static final Map<String, String> K8S = Map.of("KUBERNETES_SERVICE_HOST", "10.0.0.1");

    // ---- helpers ---------------------------------------------------------------------------

    /** 실제 Spring Boot 와 같은 순서: commandLineArgs?, systemProperties, systemEnvironment, 그 뒤 config 리소스. */
    private static StandardEnvironment env(Map<String, Object> envVars, OriginTrackedMapPropertySource... configSources) {
        StandardEnvironment env = new StandardEnvironment();
        MutablePropertySources sources = env.getPropertySources();
        // 실제 OS 환경 변수에 영향받지 않도록 systemEnvironment 를 테스트용으로 교체
        sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, envVars));
        for (OriginTrackedMapPropertySource source : configSources) {
            sources.addLast(source);
        }
        ConfigurationPropertySources.attach(env);
        return env;
    }

    private static OriginTrackedMapPropertySource yml(String name, Resource resource, Map<String, String> values) {
        Map<String, Object> map = new LinkedHashMap<>();
        int line = 1;
        for (Map.Entry<String, String> e : values.entrySet()) {
            TextResourceOrigin origin = new TextResourceOrigin(resource, new TextResourceOrigin.Location(line++, 1));
            map.put(e.getKey(), OriginTrackedValue.of(e.getValue(), origin));
        }
        return new OriginTrackedMapPropertySource(name, map);
    }

    private static OriginTrackedMapPropertySource classpathYml(Map<String, String> values) {
        return yml(CLASSPATH_YML_NAME, new ClassPathResource("application.yml"), values);
    }

    private static DaramSdkProperties props() {
        return new DaramSdkProperties();
    }

    // ---- tests ----------------------------------------------------------------------------

    @Test
    void localRunIsNotChecked() {
        StandardEnvironment env = env(Map.of(), classpathYml(Map.of(
                "daram.sdk.env-type", "DEV", "daram.sdk.management-url", "http://localhost:8080")));

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), Map.of()).verify();

        assertThat(result.deployed()).isFalse();
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void literalInPackagedYmlIsViolationWhenDeployed() {
        StandardEnvironment env = env(Map.of("DARAM_SDK_MANAGEMENT_URL", "http://x:8080"),
                classpathYml(Map.of("daram.sdk.env-type", "DEV")));

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), K8S).verify();

        assertThat(result.deployed()).isTrue();
        assertThat(result.violations())
                .extracting(BoundaryViolation::property, BoundaryViolation::source)
                .containsExactly(tuple("daram.sdk.env-type", BoundaryViolation.Source.LITERAL_IN_PACKAGED_CONFIG));
        assertThat(result.violations().get(0).origin()).contains("class path resource");
    }

    @Test
    void envVarViaRelaxedBindingIsNotAViolation() {
        Map<String, Object> envVars = Map.of(
                "DARAM_SDK_ENV_TYPE", "DEV",
                "DARAM_SDK_MANAGEMENT_URL", "http://x:8080",
                "DARAM_SDK_CLIENT_KEY", "k",
                "KUBERNETES_SERVICE_HOST", "10.0.0.1");
        StandardEnvironment env = env(envVars, classpathYml(Map.of(
                "daram.sdk.env-type", "PROD",
                "daram.sdk.management-url", "http://localhost:8080",
                "daram.sdk.client-key", "dk_local")));
        Map<String, String> sysEnv = new HashMap<>();
        envVars.forEach((k, v) -> sysEnv.put(k, (String) v));

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), sysEnv).verify();

        assertThat(result.deployed()).isTrue();
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void placeholderResolvedFromEnvPasses() {
        StandardEnvironment env = env(Map.of("DARAM_MANAGEMENT_URL", "http://x:8080", "DARAM_SDK_ENV_TYPE", "DEV"),
                classpathYml(Map.of("daram.sdk.management-url", "${DARAM_MANAGEMENT_URL:http://localhost:8080}")));
        Map<String, String> sysEnv = new HashMap<>(K8S);
        sysEnv.put("DARAM_MANAGEMENT_URL", "http://x:8080");
        sysEnv.put("DARAM_SDK_ENV_TYPE", "DEV");

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), sysEnv).verify();

        assertThat(result.violations()).isEmpty();
    }

    @Test
    void placeholderDefaultIsViolation() {
        StandardEnvironment env = env(Map.of("DARAM_SDK_ENV_TYPE", "DEV"),
                classpathYml(Map.of("daram.sdk.management-url", "${DARAM_MANAGEMENT_URL:http://localhost:8080}")));
        Map<String, String> sysEnv = new HashMap<>(K8S);
        sysEnv.put("DARAM_SDK_ENV_TYPE", "DEV");

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), sysEnv).verify();

        assertThat(result.violations())
                .extracting(BoundaryViolation::property, BoundaryViolation::source)
                .containsExactly(tuple("daram.sdk.management-url", BoundaryViolation.Source.PLACEHOLDER_DEFAULT));
    }

    @Test
    void missingEnvTypeIsNotSetButMissingClientKeyIsIgnored() {
        StandardEnvironment env = env(Map.of());

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), K8S).verify();

        assertThat(result.violations())
                .extracting(BoundaryViolation::property, BoundaryViolation::source)
                .containsExactlyInAnyOrder(
                        tuple("daram.sdk.env-type", BoundaryViolation.Source.NOT_SET),
                        tuple("daram.sdk.management-url", BoundaryViolation.Source.NOT_SET));
        assertThat(result.violations()).allSatisfy(v -> assertThat(v.origin()).isNull());
    }

    @Test
    void externalFileSourceIsAllowed() {
        StandardEnvironment env = env(Map.of(), yml(EXTERNAL_YML_NAME,
                new FileSystemResource("/config/application.yml"), Map.of(
                        "daram.sdk.env-type", "DEV",
                        "daram.sdk.management-url", "http://x:8080",
                        "daram.sdk.client-key", "k")));

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), K8S).verify();

        assertThat(result.deployed()).isTrue();
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void systemPropertiesAndCommandLineArePassed() {
        StandardEnvironment env = env(Map.of(), classpathYml(Map.of(
                "daram.sdk.env-type", "DEV", "daram.sdk.management-url", "http://localhost:8080")));
        env.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
                Map.of("daram.sdk.env-type", "DEV")));
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                new MapPropertySource(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                        Map.of("daram.sdk.management-url", "http://x:8080")));

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), K8S).verify();

        assertThat(result.violations()).isEmpty();
    }

    @Test
    void offModeSkips() {
        StandardEnvironment env = env(Map.of(), classpathYml(Map.of("daram.sdk.env-type", "DEV")));
        DaramSdkProperties props = props();
        props.getConfigBoundary().setMode(ConfigBoundaryMode.OFF);

        BoundaryResult result = new ConfigBoundaryVerifier(env, props, K8S).enforce();

        assertThat(result.mode()).isEqualTo(ConfigBoundaryMode.OFF);
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void deployedOverrideFalseSkips() {
        StandardEnvironment env = env(Map.of(), classpathYml(Map.of("daram.sdk.env-type", "DEV")));
        DaramSdkProperties props = props();
        props.getConfigBoundary().setDeployed(false);
        props.getConfigBoundary().setMode(ConfigBoundaryMode.STRICT);

        BoundaryResult result = new ConfigBoundaryVerifier(env, props, K8S).enforce();

        assertThat(result.deployed()).isFalse();
        assertThat(result.violations()).isEmpty();
    }

    @Test
    void deployedOverrideTrueChecksWithoutKubernetes() {
        StandardEnvironment env = env(Map.of("DARAM_SDK_MANAGEMENT_URL", "http://x:8080"),
                classpathYml(Map.of("daram.sdk.env-type", "DEV")));
        DaramSdkProperties props = props();
        props.getConfigBoundary().setDeployed(true);

        BoundaryResult result = new ConfigBoundaryVerifier(env, props, Map.of()).verify();

        assertThat(result.deployed()).isTrue();
        assertThat(result.violations()).extracting(BoundaryViolation::property)
                .containsExactly("daram.sdk.env-type");
    }

    @Test
    void strictModeThrowsWithPropertyNamesOnly() {
        StandardEnvironment env = env(Map.of("DARAM_SDK_MANAGEMENT_URL", "http://x:8080"),
                classpathYml(Map.of("daram.sdk.env-type", "DEV")));
        DaramSdkProperties props = props();
        props.getConfigBoundary().setMode(ConfigBoundaryMode.STRICT);

        assertThatThrownBy(() -> new ConfigBoundaryVerifier(env, props, K8S).enforce())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("daram.sdk.env-type")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("DEV"));
    }

    @Test
    void warnModeLogsWithoutValues(CapturedOutput output) {
        StandardEnvironment env = env(
                Map.of("DARAM_SDK_ENV_TYPE", "DEV", "DARAM_SDK_MANAGEMENT_URL", "http://x:8080"),
                classpathYml(Map.of("daram.sdk.client-key", "dk_secret_value_123")));

        ConfigBoundaryVerifier verifier = new ConfigBoundaryVerifier(env, props(), K8S);
        BoundaryResult result = verifier.enforce();

        assertThat(result.mode()).isEqualTo(ConfigBoundaryMode.WARN);
        assertThat(result.violations()).extracting(BoundaryViolation::property)
                .containsExactly("daram.sdk.client-key");
        assertThat(verifier.getLastResult()).isSameAs(result);
        assertThat(output).contains("daram.sdk.client-key").contains("LITERAL_IN_PACKAGED_CONFIG");
        assertThat(output).doesNotContain("dk_secret");
    }

    @Test
    void getLastResultBeforeEnforceReturnsVerifyResult() {
        StandardEnvironment env = env(Map.of(), classpathYml(Map.of("daram.sdk.env-type", "DEV")));

        BoundaryResult result = new ConfigBoundaryVerifier(env, props(), Map.of()).getLastResult();

        assertThat(result.deployed()).isFalse();
        assertThat(result.mode()).isEqualTo(ConfigBoundaryMode.WARN);
    }

    @Test
    void modeAndDeployedBindFromEnvVars() {
        StandardEnvironment env = env(Map.of(
                "DARAM_SDK_CONFIG_BOUNDARY_MODE", "STRICT",
                "DARAM_SDK_CONFIG_BOUNDARY_DEPLOYED", "true"));

        DaramSdkProperties bound = Binder.get(env).bind("daram.sdk", DaramSdkProperties.class).get();

        assertThat(bound.getConfigBoundary().getMode()).isEqualTo(ConfigBoundaryMode.STRICT);
        assertThat(bound.getConfigBoundary().getDeployed()).isTrue();
        assertThat(new DaramSdkProperties().getConfigBoundary().getDeployed()).isNull();
    }

    // ---- auto-configuration: 기동 시 enforce() 1회 ------------------------------------------

    private ApplicationContextRunner runner(Path tempDir) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DaramAutoConfiguration.class))
                .withInitializer(ctx -> ctx.getEnvironment().getPropertySources()
                        .addLast(classpathYml(Map.of("daram.sdk.env-type", "DEV"))))
                .withPropertyValues(
                        "daram.sdk.local-cache-dir=" + tempDir,
                        "daram.sdk.batch.enabled=false",
                        "daram.sdk.management-url=http://x:8080",
                        "daram.sdk.config-boundary.deployed=true");
    }

    @Test
    void contextFailsToStartUnderStrictWithViolation(@TempDir Path tempDir) {
        runner(tempDir)
                .withPropertyValues("daram.sdk.config-boundary.mode=STRICT")
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(ctx.getStartupFailure()).rootCause()
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("daram.sdk.env-type");
                });
    }

    @Test
    void contextStartsUnderWarnWithViolation(@TempDir Path tempDir) {
        runner(tempDir).run(ctx -> {
            assertThat(ctx).hasNotFailed();
            BoundaryResult last = ctx.getBean(ConfigBoundaryVerifier.class).getLastResult();
            assertThat(last.mode()).isEqualTo(ConfigBoundaryMode.WARN);
            assertThat(last.violations()).extracting(BoundaryViolation::property)
                    .containsExactly("daram.sdk.env-type");
        });
    }
}
