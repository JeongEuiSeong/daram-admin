package com.daram.admin.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("daram.management-api")
public record ManagementApiProperties(
        @DefaultValue("http://localhost:8080") String baseUrl,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout) {
}
