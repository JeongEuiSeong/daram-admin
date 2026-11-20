package com.daram.admin.common.model;

import com.daram.admin.common.enums.AuthType;
import com.daram.admin.common.enums.TracingMode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApiDefinitionModel implements Serializable {
    private String apiId;
    private String name;
    private String description;
    private String httpMethod;
    private String path;
    
    @Builder.Default
    private Map<String, String> headers = new HashMap<>();
    
    @Builder.Default
    private Map<String, String> queryParams = new HashMap<>();
    
    @Builder.Default
    private Map<String, String> pathParams = new HashMap<>();
    
    @Builder.Default
    private String contentType = "application/json";
    
    @Builder.Default
    private String accept = "application/json";

    private AuthType authType;
    private String secretRefId;

    private ResilienceConfig resilienceConfig;

    @Builder.Default
    private Boolean isIdempotent = false;

    @Builder.Default
    private String idempotencyHeaderName = "X-Idempotency-Key";

    @Builder.Default
    private Boolean enabled = true;

    @Builder.Default
    private TracingMode tracingMode = TracingMode.OFF;
}
