package com.wallace.whocool.config;

import java.util.List;
import java.util.Map;
import com.wallace.whocool.common.ApiError;
import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.security.CurrentUserFilter;
import com.wallace.whocool.security.LoginUserDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder("pbkdf2", Map.of(
                "pbkdf2", Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()));
    }

    @Bean
    UserDetailsService userDetailsService(UserMapper users) {
        return accountName -> {
            var account = users.findByUsername(AccountIdentifier.normalize(accountName));
            if (account == null) {
                throw new UsernameNotFoundException("Account not found");
            }
            return new LoginUserDetails(account);
        };
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(passwords);
        return new ProviderManager(provider);
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(CsrfTokenRepository csrf) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrf)));
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository contexts,
            CsrfTokenRepository csrf, UserMapper users, AccessMapper access, JsonMapper json) throws Exception {
        http
            .securityContext(config -> config.securityContextRepository(contexts))
            .csrf(config -> config.csrfTokenRepository(csrf))
            .authorizeHttpRequests(config -> config
                    // 公开注册已关闭，旧地址及其子路径对所有身份、所有方法均禁止。
                    .requestMatchers("/auth/register", "/auth/register/**").denyAll()
                    .requestMatchers("/auth/csrf", "/auth/login", "/actuator/health", "/error").permitAll()
                    .requestMatchers("/manyibao-accounts/*/inventory/**").hasAuthority("inventory:access")
                    .requestMatchers("/manyibao-accounts/*/demand/**").hasAuthority("demand:access")
                    // 腌制路由位于销售前缀下，应先匹配，使用独立的腌制权限。
                    .requestMatchers("/manyibao-accounts/*/sales/marinade/**").hasAuthority("marinade:access")
                    .requestMatchers("/manyibao-accounts/*/sales/**").hasAuthority("sales:access")
                    .requestMatchers("/manyibao-accounts/*/scrap/**").hasAuthority("scrap:access")
                    .requestMatchers("/work-hours/**").hasAuthority("work-hours:access")
                    .requestMatchers("/schedules/**").hasAuthority("schedules:access")
                    .anyRequest().authenticated())
            .exceptionHandling(config -> config
                    .authenticationEntryPoint((request, response, error) -> {
                        response.setStatus(401);
                        response.setContentType("application/json;charset=UTF-8");
                        json.writeValue(response.getWriter(), new ApiError("UNAUTHENTICATED", "请先登录"));
                    })
                    .accessDeniedHandler((request, response, error) -> {
                        response.setStatus(403);
                        response.setContentType("application/json;charset=UTF-8");
                        boolean csrfError = error instanceof CsrfException;
                        json.writeValue(response.getWriter(), new ApiError(
                                csrfError ? "CSRF_INVALID" : "FORBIDDEN",
                                csrfError ? "请求凭证已失效，请刷新后重试" : "没有执行此操作的权限"));
                    }))
            .logout(config -> config.logoutUrl("/auth/logout")
                    .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
            .addFilterBefore(new CurrentUserFilter(users, access), AnonymousAuthenticationFilter.class);
        return http.build();
    }
}
