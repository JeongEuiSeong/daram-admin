package com.daram.admin.common.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchLockRequest {
    private String lockKey;
    private String instanceId;
    private long ttlSeconds;
}
