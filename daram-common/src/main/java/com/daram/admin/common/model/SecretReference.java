package com.daram.admin.common.model;

import com.daram.admin.common.enums.SecretProviderType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecretReference implements Serializable {
    private String refId;
    private SecretProviderType providerType;
    private String keyPath;
    private String secretKey;
    private String version;
}
