package com.wallace.whocool.security;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/** 持久会话续用 Spring Session 的不透明会话标识，并单独记录固定到期时间。 */
public record RememberedSession(Instant expiresAt, int originalTimeoutSeconds) implements Serializable {
    private static final Duration LIFETIME = Duration.ofDays(30);
    private static final String ATTRIBUTE = RememberedSession.class.getName();

    /** 在成功登录并完成会话标识轮换后设置有效期，重新用普通方式登录时恢复原空闲超时。 */
    public static void configure(HttpServletRequest request, boolean rememberMe) {
        HttpSession session = request.getSession();
        var previous = (RememberedSession) session.getAttribute(ATTRIBUTE);
        if (rememberMe) {
            int originalTimeout = previous == null ? session.getMaxInactiveInterval() : previous.originalTimeoutSeconds();
            session.setAttribute(ATTRIBUTE, new RememberedSession(Instant.now().plus(LIFETIME), originalTimeout));
            session.setMaxInactiveInterval((int) LIFETIME.toSeconds());
            request.setAttribute(ATTRIBUTE, session.getId());
        } else if (previous != null) {
            session.removeAttribute(ATTRIBUTE);
            session.setMaxInactiveInterval(previous.originalTimeoutSeconds());
        }
    }

    /** 仅本次成功登录签发的会话 Cookie 使用持久有效期，删除 Cookie 由 Spring Session 处理。 */
    public static int cookieMaxAge(HttpServletRequest request, String sessionId, int defaultMaxAge) {
        return defaultMaxAge < 0 && sessionId.equals(request.getAttribute(ATTRIBUTE))
                ? (int) LIFETIME.toSeconds() : defaultMaxAge;
    }

    /** 普通及历史会话沿用空闲超时，持久会话到达固定截止时间即失效。 */
    public static boolean isExpired(HttpSession session, Instant now) {
        return session != null && session.getAttribute(ATTRIBUTE) instanceof RememberedSession remembered
                && !now.isBefore(remembered.expiresAt());
    }
}
