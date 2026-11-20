package com.daram.admin.common.model;

import com.daram.admin.common.enums.PolicyDataType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SystemPolicyModel implements Serializable {
    private String policyKey;
    private String name;
    private String description;
    private PolicyDataType dataType;

    private String defaultValue;
    private String currentValue;

    @Builder.Default
    private List<String> allowedValues = new ArrayList<>();

    private Double minNumber;
    private Double maxNumber;
    private String jsonSchema;
}
