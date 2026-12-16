package com.wallace.whocool.security;

import java.io.IOException;
import java.time.Instant;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** 每次请求重新读取当前权限，确保旧会话无法继续使用已撤销的授权。 */
public class CurrentUserFilter extends OncePerRequestFilter {
    private final UserMapper users;
    private final AccessMapper access;

    public CurrentUserFilter(UserMapper users, AccessMapper access) {
        this.users = users;
        this.access = access;
    }

    /** SSE 结束时容器会重新分派到原业务路径。必须重新装载权限，否则响应已提交后会被拒绝。 */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal) {
            var session = request.getSession(false);
            // 先检查固定截止时间，避免 JDBC 会话因持续访问而延长免登录期限。
            UserAccount account = RememberedSession.isExpired(session, Instant.now())
                    ? null : users.findById(principal.id());
            if (account == null || !account.enabled() || account.credentialVersion() != principal.credentialVersion()
                    || !account.username().equals(principal.username())) {
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
            } else {
                var authorities = access.findUserPermissions(principal.id()).stream()
                        .map(SimpleGrantedAuthority::new).toList();
                // 并发请求可能共享同一上下文，因此创建新对象替换，而不修改共享对象。
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities));
                SecurityContextHolder.setContext(context);
            }
        }
        chain.doFilter(request, response);
    }
}
