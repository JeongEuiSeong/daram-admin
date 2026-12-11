package com.daram.admin.sdk.config.boundary;

import com.daram.admin.sdk.config.DaramSdkProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.source.ConfigurationProperty;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.origin.Origin;
import org.springframework.core.env.CommandLinePropertySource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * 배포 환경(k8s)에서 {@code daram.sdk.env-type / management-url / client-key} 가 이미지 내부 classpath 설정이 아니라
 * 환경 변수·시스템 프로퍼티·외부 설정에서 왔는지 검사한다. 로그·예외에는 값이 아니라 이름·출처만 남긴다.
 */
public class ConfigBoundaryVerifier {

    private static final Logger log = LoggerFactory.getLogger(ConfigBoundaryVerifier.class);

    static final String ENV_TYPE = "daram.sdk.env-type";
    static final String MANAGEMENT_URL = "daram.sdk.management-url";
    static final String CLIENT_KEY = "daram.sdk.client-key";
    private static final List<String> TARGETS = List.of(ENV_TYPE, MANAGEMENT_URL, CLIENT_KEY);

    /** {@code ConfigurationPropertySources.attach()} 가 붙이는 래퍼 PropertySource 이름 */
    private static final String ATTACHED_SOURCE_NAME = "configurationProperties";
    private static final String K8S_MARKER = "KUBERNETES_SERVICE_HOST";
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\$\\{([^:}]+)(:.*)?\\}$");

    private final ConfigurableEnvironment env;
    private final DaramSdkProperties props;
    private final Map<String, String> systemEnv;
    private volatile BoundaryResult lastResult;

    public ConfigBoundaryVerifier(ConfigurableEnvironment env, DaramSdkProperties props, Map<String, String> systemEnv) {
        this.env = env;
        this.props = props;
        this.systemEnv = systemEnv == null ? Map.of() : systemEnv;
    }

    public BoundaryResult verify() {
        DaramSdkProperties.ConfigBoundary cfg = props.getConfigBoundary();
        ConfigBoundaryMode mode = cfg.getMode() == null ? ConfigBoundaryMode.WARN : cfg.getMode();
        boolean deployed = cfg.getDeployed() != null ? cfg.getDeployed() : systemEnv.containsKey(K8S_MARKER);
        if (mode == ConfigBoundaryMode.OFF || !deployed) {
            return new BoundaryResult(mode, deployed, List.of());
        }
        List<BoundaryViolation> violations = new ArrayList<>();
        for (String name : TARGETS) {
            BoundaryViolation v = check(name);
            if (v != null) {
                violations.add(v);
            }
        }
        return new BoundaryResult(mode, deployed, violations);
    }

    /** 마지막 {@link #enforce()} 결과. 아직 실행 전이면 {@link #verify()} 결과. */
    public BoundaryResult getLastResult() {
        BoundaryResult r = lastResult;
        return r != null ? r : verify();
    }

    public BoundaryResult enforce() {
        BoundaryResult result = verify();
        lastResult = result;
        for (BoundaryViolation v : result.violations()) {
            log.warn("[Daram 설정 경계] {} 가 배포 환경 변수/외부 설정이 아닌 {}({})에서 왔습니다",
                    v.property(), v.source(), v.origin());
        }
        if (result.mode() == ConfigBoundaryMode.STRICT && !result.violations().isEmpty()) {
            String list = result.violations().stream()
                    .map(v -> v.property() + "=" + v.source())
                    .collect(Collectors.joining(", "));
            throw new IllegalStateException("Daram config boundary violations (STRICT): " + list);
        }
        return result;
    }

    /** 우선순위 순으로 처음 값을 가진 출처를 찾아 판정. 위반이 아니면 null. */
    private BoundaryViolation check(String name) {
        ConfigurationPropertyName key = ConfigurationPropertyName.of(name);
        for (ConfigurationPropertySource source : ConfigurationPropertySources.get(env)) {
            PropertySource<?> underlying = underlying(source);
            if (underlying != null && ATTACHED_SOURCE_NAME.equals(underlying.getName())) {
                // ConfigurationPropertySources.attach() 래퍼 — 다른 출처를 다시 감싼 것이므로 건너뜀
                // (Spring Boot 도 순회 시 제외하지만 방어적으로 한 번 더 확인)
                continue;
            }
            ConfigurationProperty property = source.getConfigurationProperty(key);
            if (property == null) {
                continue;
            }
            return judge(name, underlying, property);
        }
        // client-key 미설정은 기존 미설정 WARN 이 담당
        return CLIENT_KEY.equals(name) ? null : new BoundaryViolation(name, BoundaryViolation.Source.NOT_SET, null);
    }

    private BoundaryViolation judge(String name, PropertySource<?> underlying, ConfigurationProperty property) {
        if (isTrustedSource(underlying)) {
            return null;
        }
        Origin origin = property.getOrigin();
        String originText = origin != null ? origin.toString() : null;
        Object rawValue = property.getValue();
        String raw = rawValue == null ? "" : rawValue.toString().trim();

        Matcher m = PLACEHOLDER.matcher(raw);
        if (m.matches()) {
            String ref = m.group(1).trim();
            if (systemEnv.containsKey(ref) || System.getProperties().containsKey(ref)) {
                return null;
            }
            return new BoundaryViolation(name, BoundaryViolation.Source.PLACEHOLDER_DEFAULT, originText);
        }
        String sourceName = underlying != null ? underlying.getName() : null;
        if (isClasspath(originText) || isClasspath(sourceName)) {
            return new BoundaryViolation(name, BoundaryViolation.Source.LITERAL_IN_PACKAGED_CONFIG,
                    originText != null ? originText : sourceName);
        }
        return null; // 외부 파일·ConfigMap 마운트 등 이미지 밖
    }

    private static boolean isTrustedSource(PropertySource<?> ps) {
        if (ps == null) {
            return false;
        }
        if (ps instanceof SystemEnvironmentPropertySource) {
            return true;
        }
        String n = ps.getName();
        return StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME.equals(n)
                || CommandLinePropertySource.COMMAND_LINE_PROPERTY_SOURCE_NAME.equals(n);
    }

    private static boolean isClasspath(String text) {
        return text != null && (text.contains("class path resource") || text.contains("classpath:"));
    }

    private static PropertySource<?> underlying(ConfigurationPropertySource source) {
        Object u = source.getUnderlyingSource();
        return u instanceof PropertySource<?> ps ? ps : null;
    }
}
