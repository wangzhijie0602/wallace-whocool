package com.wallace.whocool.controller;

import com.wallace.whocool.dto.LoginRequest;
import com.wallace.whocool.security.LoginUserDetails;
import com.wallace.whocool.security.RememberedSession;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AccessService;
import com.wallace.whocool.vo.UserView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private final AccessService profiles;
    private final AuthenticationManager authentication;
    private final SessionAuthenticationStrategy sessions;
    private final SecurityContextRepository contexts;

    public AuthController(AccessService profiles,
            AuthenticationManager authentication, SessionAuthenticationStrategy sessions,
            SecurityContextRepository contexts) {
        this.profiles = profiles;
        this.authentication = authentication;
        this.sessions = sessions;
        this.contexts = contexts;
    }

    @GetMapping("/csrf")
    public CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getHeaderName(), token.getToken());
    }

    /**
     * 登录成功后按用户选择签发普通会话或固定有效期为 30 天的会话。
     *
     * @throws BadCredentialsException 用户名或密码错误，或校验期间账号状态或凭据版本发生变化
     */
    @PostMapping("/login")
    public UserView login(@Valid @RequestBody LoginRequest credentials,
                         HttpServletRequest request, HttpServletResponse response) {
        var verified = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(
                credentials.account(), credentials.password()));
        var details = (LoginUserDetails) verified.getPrincipal();
        var account = profiles.requireUser(details.userId());
        // 密码校验完成后重新确认凭据版本，以免并发重置或停用时保存过期身份。
        if (!account.enabled() || account.credentialVersion() != details.credentialVersion()) {
            throw new BadCredentialsException("登录校验期间账号凭据发生变化或账号已停用");
        }
        UserView user = profiles.view(account);
        var principal = new SessionPrincipal(user.id(), user.username(), details.credentialVersion());
        var loggedIn = UsernamePasswordAuthenticationToken.authenticated(principal, null, verified.getAuthorities());
        // 自定义 JSON 登录必须轮换会话标识和 CSRF 令牌，并显式保存认证上下文。
        sessions.onAuthentication(loggedIn, request, response);
        RememberedSession.configure(request, Boolean.TRUE.equals(credentials.rememberMe()));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(loggedIn);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return user;
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal SessionPrincipal principal) {
        return profiles.view(profiles.requireUser(principal.id()));
    }

    public record CsrfView(String headerName, String token) { }
}
