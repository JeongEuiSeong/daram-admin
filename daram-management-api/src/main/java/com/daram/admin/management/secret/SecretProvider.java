package com.daram.admin.management.secret;

import com.daram.admin.common.enums.EnvironmentType;
import com.daram.admin.common.enums.SecretProviderType;

public interface SecretProvider {
    SecretProviderType getProviderType();

    String storeSecret(String projectKey, EnvironmentType envType, String secretKey, String plainValue);

    String resolveSecret(String projectKey, EnvironmentType envType, String refId);
}
