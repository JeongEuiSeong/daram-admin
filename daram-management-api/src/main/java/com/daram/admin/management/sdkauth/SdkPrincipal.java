package com.daram.admin.management.sdkauth;

import com.daram.admin.common.enums.EnvironmentType;

public record SdkPrincipal(Long clientId, String clientName, String projectKey, EnvironmentType envType) {
}
