package com.threadly.config;

import com.threadly.entity.User;
import com.threadly.repository.UserRepository;
import com.threadly.service.JwtService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class OAuth2SuccessHandler implements AuthenticationSuccessHandler {

    private static final int MIN_USERNAME_LENGTH = 3;
    private static final int MAX_USERNAME_LENGTH = 20;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private OAuth2AuthorizedClientService authorizedClientService;

    @Value("${app.frontend-url}")
    private String frontendUrl;

    private final RestClient restClient = RestClient.create();

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException, ServletException {
        OAuth2AuthenticationToken tokenAuth = (OAuth2AuthenticationToken) authentication;
        String provider = tokenAuth.getAuthorizedClientRegistrationId();
        OAuth2User oAuth2User = (OAuth2User) authentication.getPrincipal();

        String verifiedEmail;

        if ("google".equals(provider)) {
            String email = oAuth2User.getAttribute("email");
            boolean emailVerified = Boolean.TRUE.equals(oAuth2User.getAttribute("email_verified"));
            if (email == null || email.isBlank() || !emailVerified) {
                redirectError(response, "email_not_verified");
                return;
            }
            verifiedEmail = email.trim();
        } else if ("github".equals(provider)) {
            OAuth2AuthorizedClient client = authorizedClientService.loadAuthorizedClient(provider, authentication.getName());
            if (client == null || client.getAccessToken() == null) {
                redirectError(response, "verified_email_required");
                return;
            }
            verifiedEmail = resolveGithubVerifiedPrimaryEmail(client.getAccessToken().getTokenValue());
            if (verifiedEmail == null) {
                redirectError(response, "verified_email_required");
                return;
            }
        } else {
            redirectError(response, "unsupported_provider");
            return;
        }

        String finalEmail = verifiedEmail;
        User user = userRepository.findByEmail(finalEmail)
                .map(existing -> {
                    if ("LOCAL".equalsIgnoreCase(existing.getProvider())) {
                        existing.setPassword(null);
                        existing.setProvider(provider.toUpperCase());
                        existing.setTokenVersion(existing.getTokenVersion() + 1);
                        return userRepository.save(existing);
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    User newUser = new User();
                    newUser.setEmail(finalEmail);
                    newUser.setUsername(generateUniqueUsername(finalEmail));
                    newUser.setPassword(null);
                    newUser.setProvider(provider.toUpperCase());
                    return userRepository.save(newUser);
                });

        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", user.getId());
        claims.put("tokenVersion", user.getTokenVersion());

        String token = jwtService.createToken(claims, user.getUsername());
        response.sendRedirect(frontendUrl + "/oauth/callback?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8));
    }

    protected String resolveGithubVerifiedPrimaryEmail(String accessToken) {
        try {
            List<GithubEmail> emails = fetchGithubEmails(accessToken);
            if (emails == null) {
                return null;
            }
            return emails.stream()
                    .filter(e -> e.primary() && e.verified() && e.email() != null && !e.email().isBlank())
                    .map(e -> e.email().trim())
                    .findFirst()
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    protected List<GithubEmail> fetchGithubEmails(String accessToken) {
        return restClient.get()
                .uri("https://api.github.com/user/emails")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }

    String generateUniqueUsername(String email) {
        String prefix = email.split("@", 2)[0];
        String sanitized = prefix.replaceAll("[^a-zA-Z0-9._-]", "");
        if (sanitized.isEmpty()) {
            sanitized = "user";
        }
        if (sanitized.length() < MIN_USERNAME_LENGTH) {
            sanitized = sanitized + "_".repeat(MIN_USERNAME_LENGTH - sanitized.length());
        }
        String base = sanitized.length() > MAX_USERNAME_LENGTH
                ? sanitized.substring(0, MAX_USERNAME_LENGTH)
                : sanitized;

        if (userRepository.findByUsername(base).isEmpty()) {
            return base;
        }

        int suffix = 1;
        while (true) {
            String suffixStr = String.valueOf(suffix);
            int maxBaseLen = MAX_USERNAME_LENGTH - suffixStr.length();
            String trimmedBase = base.length() > maxBaseLen ? base.substring(0, maxBaseLen) : base;
            String candidate = trimmedBase + suffixStr;
            if (candidate.length() >= MIN_USERNAME_LENGTH && userRepository.findByUsername(candidate).isEmpty()) {
                return candidate;
            }
            suffix++;
        }
    }

    private void redirectError(HttpServletResponse response, String error) throws IOException {
        response.sendRedirect(frontendUrl + "/oauth/callback?error=" + URLEncoder.encode(error, StandardCharsets.UTF_8));
    }

    record GithubEmail(String email, boolean primary, boolean verified) {}
}
