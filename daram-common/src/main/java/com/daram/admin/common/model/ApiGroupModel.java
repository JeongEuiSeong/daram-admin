package com.daram.admin.common.model;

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
public class ApiGroupModel implements Serializable {
    private String groupId;
    private String name;
    private String description;

    @Builder.Default
    private Map<String, String> defaultHeaders = new HashMap<>();

    private ResilienceConfig defaultResilienceConfig;

    @Builder.Default
    private List<ApiDefinitionModel> apis = new ArrayList<>();
}
