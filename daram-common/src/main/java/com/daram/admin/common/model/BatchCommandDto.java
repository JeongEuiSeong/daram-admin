package com.daram.admin.common.model;

import com.daram.admin.common.enums.BatchCommandType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchCommandDto {
    private String commandId;
    private String jobKey;
    private BatchCommandType commandType;
    private String targetExecutionId;
    private String paramsJson;
    private String requestedBy;
}
