package com.wallace.whocool;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class WallaceWhocoolApplication {

    public static void main(String[] args) {
        // 允许 CONNECT 的代理 Basic 认证；代理凭据只附加给固定出口，不改变 TLS 校验。
        String property="jdk.http.auth.tunneling.disabledSchemes";
        String disabled=java.util.Arrays.stream(System.getProperty(property,"Basic").split(","))
                .map(String::trim).filter(scheme->!scheme.equalsIgnoreCase("Basic"))
                .collect(java.util.stream.Collectors.joining(","));
        System.setProperty(property,disabled);
        SpringApplication.run(WallaceWhocoolApplication.class, args);
    }
}
