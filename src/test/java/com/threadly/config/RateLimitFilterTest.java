package com.threadly.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RateLimitFilter();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletResponse send(String method, String path, String remoteAddr, String xff) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, "/api" + path);
        req.setContextPath("/api");
        req.setServletPath(path);
        req.setRemoteAddr(remoteAddr);
        if (xff != null) {
            req.addHeader("X-Forwarded-For", xff);
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }

    private void authenticate(String username) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(username, null, Collections.emptyList())
        );
    }

    @Test
    void healthEndpointIsExcludedFromRateLimiting() throws Exception {
        for (int i = 0; i < 200; i++) {
            MockHttpServletResponse res = send("GET", "/health", "10.0.0.1", null);
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }

    @Test
    void loginLimitedTo5PerMinutePerIpAndIgnoresXForwardedFor() throws Exception {
        for (int i = 0; i < 5; i++) {
            MockHttpServletResponse res = send("POST", "/auth/login", "10.0.0.2", "1.2.3." + i);
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse blocked = send("POST", "/auth/login", "10.0.0.2", "9.9.9.9");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
        assertThat(Long.parseLong(blocked.getHeader("Retry-After"))).isGreaterThanOrEqualTo(1L);

        // Different remoteAddr still gets its own bucket
        assertThat(send("POST", "/auth/login", "10.0.0.3", null).getStatus()).isEqualTo(200);
    }

    @Test
    void registerLimitedTo3PerMinutePerIp() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(send("POST", "/auth/register", "10.0.0.4", null).getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blocked = send("POST", "/auth/register", "10.0.0.4", null);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
    }

    @Test
    void writesLimitedTo30PerMinutePerUser() throws Exception {
        authenticate("alice");
        String[] writeCalls = {
                "POST:/posts",
                "POST:/posts/1/comment",
                "POST:/posts/1/vote",
                "POST:/users/2/follow",
                "PUT:/users/me",
                "DELETE:/posts/1"
        };
        for (int i = 0; i < 30; i++) {
            String[] parts = writeCalls[i % writeCalls.length].split(":");
            assertThat(send(parts[0], parts[1], "10.0.0.5", null).getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse aliceBlocked = send("POST", "/posts", "10.0.0.5", null);
        assertThat(aliceBlocked.getStatus()).isEqualTo(429);
        assertThat(aliceBlocked.getHeader("Retry-After")).isNotBlank();

        // Bob on same IP gets his own 30/min bucket
        authenticate("bob");
        assertThat(send("POST", "/posts", "10.0.0.5", null).getStatus()).isEqualTo(200);
    }

    @Test
    void everythingElseLimitedTo120PerMinutePerIp() throws Exception {
        for (int i = 0; i < 120; i++) {
            assertThat(send("GET", "/posts/feed/trending", "10.0.0.6", null).getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blocked = send("GET", "/posts/feed/trending", "10.0.0.6", null);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
    }
}
