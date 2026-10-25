package com.wallace.whocool.controller;

import com.wallace.whocool.dto.LoginRequest;
import com.wallace.whocool.dto.RegisterRequest;
import com.wallace.whocool.security.LoginUserDetails;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AccessService;
import com.wallace.whocool.service.RegistrationService;
import com.wallace.whocool.vo.UserView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private final RegistrationService registration;
    private final AccessService profiles;
    private final AuthenticationManager authentication;
    private final SessionAuthenticationStrategy sessions;
    private final SecurityContextRepository contexts;

    public AuthController(RegistrationService registration, AccessService profiles,
            AuthenticationManager authentication, SessionAuthenticationStrategy sessions,
            SecurityContextRepository contexts) {
        this.registration = registration;
        this.profiles = profiles;
        this.authentication = authentication;
        this.sessions = sessions;
        this.contexts = contexts;
    }

    @GetMapping("/csrf")
    public CsrfView csrf(CsrfToken token) { return new CsrfView(token.getHeaderName(), token.getToken()); }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserView register(@Valid @RequestBody RegisterRequest request) {
        return registration.register(request);
    }

    @PostMapping("/login")
    public UserView login(@Valid @RequestBody LoginRequest credentials,
                         HttpServletRequest request, HttpServletResponse response) {
        var verified = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(
                credentials.account(), credentials.password()));
        var details = (LoginUserDetails) verified.getPrincipal();
        UserView user = profiles.view(profiles.requireUser(details.userId()));
        var principal = new SessionPrincipal(user.id(), user.username());
        var loggedIn = UsernamePasswordAuthenticationToken.authenticated(principal, null, verified.getAuthorities());
        // Custom JSON login must rotate the session/CSRF token and explicitly persist the context.
        sessions.onAuthentication(loggedIn, request, response);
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
