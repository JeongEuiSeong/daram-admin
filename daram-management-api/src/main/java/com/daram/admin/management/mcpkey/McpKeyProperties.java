package com.daram.admin.management.mcpkey;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/** daram.mcp.* 설정. */
@Getter
@Setter
@ConfigurationProperties("daram.mcp")
public class McpKeyProperties {
    private int maxActiveKeys = 5;
    private int defaultExpiryDays = 30;
    private int maxExpiryDays = 90;
    private int requestsPerMinute = 60;
    /** 이 대역에서 온 요청일 때만 X-Forwarded-For 를 믿는다. */
    private List<String> trustedProxyCidrs = new ArrayList<>();
}
