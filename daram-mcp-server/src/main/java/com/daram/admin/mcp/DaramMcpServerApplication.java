package com.daram.admin.mcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** 팀원의 MCP 키를 관리 서버에 그대로 전달하는 상태 없는 MCP 서버. 권한은 관리 서버가 모두 판단한다. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class DaramMcpServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DaramMcpServerApplication.class, args);
    }
}
