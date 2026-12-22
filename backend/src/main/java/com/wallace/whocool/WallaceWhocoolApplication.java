package com.wallace.whocool;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
public class WallaceWhocoolApplication {
    // HTTP 联调不领取开发库已有任务，也不清理其他用户的过期数据。
    @Configuration(proxyBeanMethods = false)
    @Profile("!mysql-dev-check")
    @EnableScheduling
    static class Scheduling { }

    private static final String DISABLED_TUNNEL_AUTH_SCHEMES = "jdk.http.auth.tunneling.disabledSchemes";

    public static void main(String[] args) {
        configureTunnel();
        SpringApplication.run(WallaceWhocoolApplication.class, args);
    }

    /** 保持开发启动器和正式入口的代理认证行为一致。 */
    public static void configureTunnel() {
        // 固定出口代理需要 CONNECT Basic 认证，继续禁用部署配置列出的其他认证方式。
        String disabledSchemes = Arrays.stream(System.getProperty(DISABLED_TUNNEL_AUTH_SCHEMES, "Basic").split(","))
                .map(String::trim)
                .filter(scheme -> !scheme.equalsIgnoreCase("Basic"))
                .collect(Collectors.joining(","));
        System.setProperty(DISABLED_TUNNEL_AUTH_SCHEMES, disabledSchemes);
    }
}
