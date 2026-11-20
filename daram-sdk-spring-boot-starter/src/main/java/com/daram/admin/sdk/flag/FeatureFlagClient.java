package com.daram.admin.sdk.flag;

import com.daram.admin.common.model.ConfigurationSnapshot;
import com.daram.admin.common.model.FeatureFlagModel;
import com.daram.admin.common.util.HashUtil;
import com.daram.admin.sdk.cache.LocalSnapshotStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class FeatureFlagClient {

    private final LocalSnapshotStore snapshotStore;

    /**
     * 단순 활성화 여부 조회 (사용자 미지정)
     */
    public boolean isEnabled(String flagKey) {
        FeatureFlagModel flag = getFlag(flagKey);
        if (flag == null || !Boolean.TRUE.equals(flag.getEnabled())) {
            return false;
        }
        return flag.getRolloutPercentage() != null && flag.getRolloutPercentage() >= 100;
    }

    /**
     * 특정 사용자에 대한 Feature Flag 평가
     * (타깃 사용자 목록 -> 타깃 그룹 -> 퍼센트 롤아웃 순으로 평가)
     */
    public boolean evaluate(String flagKey, String userId, List<String> userGroups) {
        FeatureFlagModel flag = getFlag(flagKey);
        if (flag == null || !Boolean.TRUE.equals(flag.getEnabled())) {
            return false;
        }

        // 1. 특정 사용자 화이트리스트
        if (userId != null && flag.getTargetedUserIds() != null && flag.getTargetedUserIds().contains(userId)) {
            return true;
        }

        // 2. 사용자 그룹 매칭
        if (userGroups != null && flag.getTargetedGroups() != null) {
            for (String group : userGroups) {
                if (flag.getTargetedGroups().contains(group)) {
                    return true;
                }
            }
        }

        // 3. 결정론적 해시 기반 퍼센트 롤아웃 (0 ~ 100)
        if (userId != null && flag.getRolloutPercentage() != null && flag.getRolloutPercentage() > 0) {
            int bucket = HashUtil.calculateUserBucket(flagKey, userId);
            return bucket < flag.getRolloutPercentage();
        }

        return false;
    }

    private FeatureFlagModel getFlag(String flagKey) {
        ConfigurationSnapshot snapshot = snapshotStore.get();
        return snapshot != null ? snapshot.findFeatureFlag(flagKey) : null;
    }
}
