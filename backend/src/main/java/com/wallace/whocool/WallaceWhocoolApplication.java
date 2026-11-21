package com.wallace.whocool;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class WallaceWhocoolApplication {

    private static final String DISABLED_TUNNEL_AUTH_SCHEMES = "jdk.http.auth.tunneling.disabledSchemes";

    public static void main(String[] args) {
        // 固定出口代理需要 CONNECT Basic 认证，继续禁用部署配置列出的其他认证方式。
        String disabledSchemes = Arrays.stream(System.getProperty(DISABLED_TUNNEL_AUTH_SCHEMES, "Basic").split(","))
                .map(String::trim)
                .filter(scheme -> !scheme.equalsIgnoreCase("Basic"))
                .collect(Collectors.joining(","));
        System.setProperty(DISABLED_TUNNEL_AUTH_SCHEMES, disabledSchemes);
        SpringApplication.run(WallaceWhocoolApplication.class, args);
    }
}
