package com.wallace.whocool.config;

import java.util.List;
import java.util.Map;
import com.wallace.whocool.common.ApiError;
import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.security.CurrentUserFilter;
import com.wallace.whocool.security.LoginUserDetails;
import com.wallace.whocool.security.RememberedSession;
import org.springframework.boot.context.properties.PropertyMapper;
import org.springframework.boot.web.server.Cookie;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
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
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;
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
                throw new UsernameNotFoundException("账号不存在");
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
    DefaultCookieSerializer cookieSerializer(ServerProperties properties) {
        var serializer = new DefaultCookieSerializer() {
            @Override
            public void writeCookieValue(CookieValue cookie) {
                cookie.setCookieMaxAge(RememberedSession.cookieMaxAge(
                        cookie.getRequest(), cookie.getCookieValue(), cookie.getCookieMaxAge()));
                super.writeCookieValue(cookie);
            }
        };
        // 沿用 Spring Boot 的会话 Cookie 配置，生产环境仍由配置强制使用 Secure。
        var cookie = properties.getServlet().getSession().getCookie();
        var map = PropertyMapper.get();
        map.from(cookie::getName).to(serializer::setCookieName);
        map.from(cookie::getDomain).to(serializer::setDomainName);
        map.from(cookie::getPath).to(serializer::setCookiePath);
        map.from(cookie::getHttpOnly).to(serializer::setUseHttpOnlyCookie);
        map.from(cookie::getSecure).to(serializer::setUseSecureCookie);
        map.from(cookie::getMaxAge).asInt(age -> (int) age.toSeconds()).to(serializer::setCookieMaxAge);
        map.from(cookie::getSameSite).as(Cookie.SameSite::attributeValue).to(serializer::setSameSite);
        map.from(cookie::getPartitioned).to(serializer::setPartitioned);
        return serializer;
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
            // 在 CSRF 读取会话前撤销到期会话，使登录页取得新会话的 CSRF 令牌。
            .addFilterBefore(new CurrentUserFilter(users, access), CsrfFilter.class);
        return http.build();
    }
}
