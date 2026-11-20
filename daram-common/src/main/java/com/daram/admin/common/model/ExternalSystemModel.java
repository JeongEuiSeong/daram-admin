package com.daram.admin.common.model;

import com.daram.admin.common.enums.AuthType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExternalSystemModel implements Serializable {
    private String systemId;
    private String name;
    private String description;
    private String baseUrl;

    @Builder.Default
    private AuthType authType = AuthType.NO_AUTH;
    private SecretReference secretReference;

    @Builder.Default
    private Map<String, String> defaultHeaders = new HashMap<>();

    private ResilienceConfig defaultResilienceConfig;

    @Builder.Default
    private List<ApiGroupModel> apiGroups = new ArrayList<>();
}
