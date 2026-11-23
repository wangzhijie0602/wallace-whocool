package com.wallace.whocool.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import com.wallace.whocool.security.RememberedSession;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.MapSession;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.SessionRepositoryFilter;

class RememberedSessionTest {
    private static final String COOKIE_NAME = "WALLACE_SESSION";
    private static final Duration NORMAL_TIMEOUT = Duration.ofHours(8);
    private static final int REMEMBERED_SECONDS = 30 * 24 * 60 * 60;

    private final SessionRepositoryFilter<MapSession> filter = sessionFilter();

    @Test
    void rememberedLoginRotatesTheCookieAndLogoutDeletesIt() throws Exception {
        Cookie anonymous = request(null, (req, res) -> ((HttpServletRequest) req).getSession()).getCookie(COOKIE_NAME);
        var login = request(anonymous, (req, res) -> {
            var http = (HttpServletRequest) req;
            http.changeSessionId();
            RememberedSession.configure(http, true);
        });
        Cookie remembered = login.getCookie(COOKIE_NAME);
        assertThat(remembered.getValue()).isNotEqualTo(anonymous.getValue());
        assertThat(remembered.getMaxAge()).isEqualTo(REMEMBERED_SECONDS);
        assertThat(login.getHeader("Set-Cookie")).contains("HttpOnly", "Secure", "SameSite=Lax");

        var revisit = request(remembered, (req, res) -> {
            var session = ((HttpServletRequest) req).getSession(false);
            assertThat(session).isNotNull();
            assertThat(session.getMaxInactiveInterval()).isEqualTo(REMEMBERED_SECONDS);
            var policy = (RememberedSession) session.getAttribute(RememberedSession.class.getName());
            assertThat(RememberedSession.isExpired(session, policy.expiresAt().minusNanos(1))).isFalse();
            assertThat(RememberedSession.isExpired(session, policy.expiresAt())).isTrue();
        });
        assertThat(revisit.getHeader("Set-Cookie")).isNull();

        var logout = request(remembered, (req, res) -> ((HttpServletRequest) req).getSession(false).invalidate());
        assertThat(logout.getCookie(COOKIE_NAME).getMaxAge()).isZero();
        request(remembered, (req, res) -> assertThat(((HttpServletRequest) req).getSession(false)).isNull());
    }

    @Test
    void ordinaryLoginAfterRememberedLoginRestoresTheBrowserSessionCookie() throws Exception {
        Cookie remembered = request(null, (req, res) -> RememberedSession.configure((HttpServletRequest) req, true))
                .getCookie(COOKIE_NAME);
        var login = request(remembered, (req, res) -> {
            var http = (HttpServletRequest) req;
            http.changeSessionId();
            RememberedSession.configure(http, false);
            var session = http.getSession();
            assertThat(session.getMaxInactiveInterval()).isEqualTo((int) NORMAL_TIMEOUT.toSeconds());
            assertThat(RememberedSession.isExpired(session, Instant.MAX)).isFalse();
        });
        Cookie ordinary = login.getCookie(COOKIE_NAME);
        assertThat(ordinary.getValue()).isNotEqualTo(remembered.getValue());
        assertThat(ordinary.getMaxAge()).isEqualTo(-1);
    }

    private MockHttpServletResponse request(Cookie cookie, FilterChain chain) throws ServletException, IOException {
        var request = new MockHttpServletRequest();
        if (cookie != null) {
            request.setCookies(cookie);
        }
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static SessionRepositoryFilter<MapSession> sessionFilter() {
        var properties = new ServerProperties();
        var cookie = properties.getServlet().getSession().getCookie();
        cookie.setName(COOKIE_NAME);
        cookie.setSecure(true);
        cookie.setHttpOnly(true);
        var resolver = new CookieHttpSessionIdResolver();
        resolver.setCookieSerializer(new SecurityConfig().cookieSerializer(properties));
        var repository = new MapSessionRepository(new ConcurrentHashMap<>());
        repository.setDefaultMaxInactiveInterval(NORMAL_TIMEOUT);
        var filter = new SessionRepositoryFilter<>(repository);
        filter.setHttpSessionIdResolver(resolver);
        return filter;
    }
}
