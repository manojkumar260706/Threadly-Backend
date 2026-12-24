package com.threadly.config;

import com.threadly.repository.UserRepository;
import com.threadly.service.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    public JwtAuthFilter(JwtService jwtService, UserRepository userRepository) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");

        // Expect: Authorization: Bearer <token>
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);

            try {
                Long userId = jwtService.extractUserId(token);
                Integer tokenVersion = jwtService.extractTokenVersion(token);

                if (userId != null && tokenVersion != null) {
                    userRepository.findById(userId)
                            .filter(user -> tokenVersion.equals(user.getTokenVersion()))
                            .ifPresent(user -> {
                                UsernamePasswordAuthenticationToken authentication =
                                        new UsernamePasswordAuthenticationToken(
                                                user.getUsername(),
                                                null,
                                                Collections.emptyList()
                                        );

                                SecurityContextHolder.getContext()
                                        .setAuthentication(authentication);
                            });
                }

            } catch (Exception e) {
                // Invalid or expired token -> SecurityContext remains empty
            }
        }

        filterChain.doFilter(request, response);
    }
}
