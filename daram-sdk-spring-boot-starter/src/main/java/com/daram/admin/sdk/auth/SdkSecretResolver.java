package com.daram.admin.sdk.auth;

import com.daram.admin.sdk.config.AuthRejectionLogger;
import com.daram.admin.sdk.config.DaramRestClientFactory;
import com.daram.admin.sdk.config.DaramSdkProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@Slf4j
public class SdkSecretResolver {

    private final RestClient restClient;
    private final Map<String, String> resolvedSecrets = new ConcurrentHashMap<>();
    private final AuthRejectionLogger authRejectionLogger = new AuthRejectionLogger(log);

    public SdkSecretResolver(DaramSdkProperties properties) {
        this(properties, new DaramRestClientFactory());
    }

    @Autowired
    public SdkSecretResolver(DaramSdkProperties properties, DaramRestClientFactory restClientFactory) {
        this.restClient = restClientFactory.create(properties);
    }

    public String resolve(String refId) {
        if (refId == null || refId.isBlank()) {
            return null;
        }
        return resolvedSecrets.computeIfAbsent(refId, this::fetchSecret);
    }

    public void evict(String refId) {
        resolvedSecrets.remove(refId);
    }

    private String fetchSecret(String refId) {
        try {
            record SecretDto(String refId, String secretValue) {}
            SecretDto response = restClient.get()
                    .uri("/api/v1/sync/secret/{refId}", refId)
                    .retrieve()
                    .body(SecretDto.class);
            return response != null ? response.secretValue() : null;
        } catch (Exception e) {
            authRejectionLogger.report("sync/secret", e);
            log.warn("Failed to resolve secret for refId {}: {}", refId, e.getMessage());
            return null;
        }
    }
}
