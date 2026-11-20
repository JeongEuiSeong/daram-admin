package com.daram.admin.common.model;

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
public class FeatureFlagModel implements Serializable {
    private String flagKey;
    private String name;
    private String description;

    @Builder.Default
    private Boolean enabled = false;

    /**
     * 0 ~ 100 퍼센트 롤아웃
     */
    @Builder.Default
    private Integer rolloutPercentage = 0;

    /**
     * 특정 사용자 식별자 화이트리스트
     */
    @Builder.Default
    private List<String> targetedUserIds = new ArrayList<>();

    /**
     * 특정 사용자 그룹 (예: VIP, BETA_TESTER)
     */
    @Builder.Default
    private List<String> targetedGroups = new ArrayList<>();
}
