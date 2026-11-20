package com.daram.admin.management;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DaramManagementApplication {
    public static void main(String[] args) {
        SpringApplication.run(DaramManagementApplication.class, args);
    }
}
