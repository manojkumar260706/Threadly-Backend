package com.threadly.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

public class RateLimitFilter extends OncePerRequestFilter {

    private static final int LOGIN_LIMIT_PER_MIN = 5;
    private static final int REGISTER_LIMIT_PER_MIN = 3;
    private static final int WRITE_LIMIT_PER_MIN = 30;
    private static final int DEFAULT_LIMIT_PER_MIN = 120;

    private static final Pattern POST_ITEM = Pattern.compile("^/posts/[^/]+$");
    private static final Pattern POST_COMMENTS = Pattern.compile("^/posts/[^/]+/comment$");
    private static final Pattern POST_COMMENT_ITEM = Pattern.compile("^/posts/[^/]+/comment/[^/]+$");
    private static final Pattern POST_VOTE = Pattern.compile("^/posts/[^/]+/vote$");
    private static final Pattern USER_FOLLOW = Pattern.compile("^/users/[^/]+/follow$");

    private final Cache<String, Bucket> loginBuckets = buildCache(50_000);
    private final Cache<String, Bucket> registerBuckets = buildCache(50_000);
    private final Cache<String, Bucket> writeBuckets = buildCache(50_000);
    private final Cache<String, Bucket> defaultBuckets = buildCache(100_000);

    private static Cache<String, Bucket> buildCache(long maxSize) {
        return Caffeine.newBuilder()
                .maximumSize(maxSize)
                .expireAfterAccess(Duration.ofMinutes(15))
                .build();
    }

    private static Bucket newBucket(int capacityPerMinute) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(capacityPerMinute)
                .refillGreedy(capacityPerMinute, Duration.ofMinutes(1))
                .build();
        return Bucket.builder().addLimit(limit).build();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String path = resolvePath(request);
        if ("/health".equals(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        String method = request.getMethod();
        String clientIp = request.getRemoteAddr();

        Bucket bucket;
        if ("POST".equalsIgnoreCase(method) && "/auth/login".equals(path)) {
            bucket = loginBuckets.get(clientIp, k -> newBucket(LOGIN_LIMIT_PER_MIN));
        } else if ("POST".equalsIgnoreCase(method) && "/auth/register".equals(path)) {
            bucket = registerBuckets.get(clientIp, k -> newBucket(REGISTER_LIMIT_PER_MIN));
        } else if (isWriteRequest(method, path)) {
            String key = resolveAuthenticatedUsername();
            if (key == null) {
                key = "ip:" + clientIp;
            } else {
                key = "user:" + key;
            }
            bucket = writeBuckets.get(key, k -> newBucket(WRITE_LIMIT_PER_MIN));
        } else {
            bucket = defaultBuckets.get(clientIp, k -> newBucket(DEFAULT_LIMIT_PER_MIN));
        }

        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            filterChain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = Math.max(1L, (long) Math.ceil(probe.getNanosToWaitForRefill() / 1_000_000_000.0));
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(
                "{\"status\":429,\"message\":\"Too many requests\",\"timestamp\":\"" + LocalDateTime.now() + "\"}"
        );
    }

    private String resolvePath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (servletPath != null && !servletPath.isEmpty()) {
            return servletPath;
        }
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }

    private String resolveAuthenticatedUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return auth.getName();
    }

    private boolean isWriteRequest(String method, String path) {
        if ("POST".equalsIgnoreCase(method)) {
            return "/posts".equals(path)
                    || POST_COMMENTS.matcher(path).matches()
                    || POST_VOTE.matcher(path).matches()
                    || USER_FOLLOW.matcher(path).matches();
        }
        if ("PUT".equalsIgnoreCase(method)) {
            return "/users/me".equals(path);
        }
        if ("DELETE".equalsIgnoreCase(method)) {
            return "/users/me".equals(path)
                    || POST_ITEM.matcher(path).matches()
                    || POST_COMMENT_ITEM.matcher(path).matches();
        }
        return false;
    }
}
