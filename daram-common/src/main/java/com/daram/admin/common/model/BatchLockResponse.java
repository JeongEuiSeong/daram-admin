package com.daram.admin.common.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchLockResponse {
    private boolean acquired;
    private String lockKey;
    private String ownerInstanceId;
}
