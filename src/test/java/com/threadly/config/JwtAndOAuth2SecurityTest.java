package com.threadly.config;

import com.threadly.entity.User;
import com.threadly.repository.UserRepository;
import com.threadly.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtAndOAuth2SecurityTest {

    private JwtService jwtService;
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "jetSecret", "unit-test-jwt-secret-key-at-least-32-bytes-long");
        userRepository = mock(UserRepository.class);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void jwtFilterUsesCurrentUsernameFromUserIdClaim() throws Exception {
        User renamed = new User();
        renamed.setId(42L);
        renamed.setUsername("newname");
        when(userRepository.findById(42L)).thenReturn(Optional.of(renamed));

        String token = jwtService.createToken(Map.of("userId", 42L, "tokenVersion", 0), "oldname");

        JwtAuthFilter filter = new JwtAuthFilter(jwtService, userRepository);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("newname");
    }

    @Test
    void jwtFilterStaysUnauthenticatedWhenUserDeletedOrUserIdMissing() throws Exception {
        User active = new User();
        active.setId(55L);
        active.setUsername("alice");
        active.setTokenVersion(1);
        when(userRepository.findById(55L)).thenReturn(Optional.of(active));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());
        String deletedToken = jwtService.createToken(Map.of("userId", 99L, "tokenVersion", 0), "ghost");
        String noIdToken = jwtService.createToken(Map.of("tokenVersion", 0), "legacy");
        String noVersionToken = jwtService.createToken(Map.of("userId", 55L), "alice");
        String staleVersionToken = jwtService.createToken(Map.of("userId", 55L, "tokenVersion", 0), "alice");

        JwtAuthFilter filter = new JwtAuthFilter(jwtService, userRepository);

        for (String badToken : List.of(deletedToken, noIdToken, noVersionToken, staleVersionToken)) {
            MockHttpServletRequest req = new MockHttpServletRequest();
            req.addHeader("Authorization", "Bearer " + badToken);
            filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }
    }

    private OAuth2SuccessHandler createHandler(OAuth2AuthorizedClientService clientService) {
        OAuth2SuccessHandler handler = spy(new OAuth2SuccessHandler());
        ReflectionTestUtils.setField(handler, "userRepository", userRepository);
        ReflectionTestUtils.setField(handler, "jwtService", jwtService);
        ReflectionTestUtils.setField(handler, "authorizedClientService", clientService);
        ReflectionTestUtils.setField(handler, "frontendUrl", "https://app.example.com");
        return handler;
    }

    private OAuth2AuthenticationToken oauthToken(String provider, Map<String, Object> attrs, String nameKey) {
        OAuth2User user = new DefaultOAuth2User(Collections.emptyList(), attrs, nameKey);
        return new OAuth2AuthenticationToken(user, Collections.emptyList(), provider);
    }

    @Test
    void googleUnverifiedEmailIsRejected() throws Exception {
        OAuth2SuccessHandler handler = createHandler(mock(OAuth2AuthorizedClientService.class));
        OAuth2AuthenticationToken auth = oauthToken("google",
                Map.of("sub", "123", "email", "victim@example.com", "email_verified", false), "sub");
        MockHttpServletResponse res = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res, auth);

        assertThat(res.getRedirectedUrl()).isEqualTo("https://app.example.com/oauth/callback?error=email_not_verified");
        verify(userRepository, never()).findByEmail(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void googleVerifiedEmailGeneratesUniqueUsernameWithin20Chars() throws Exception {
        OAuth2SuccessHandler handler = createHandler(mock(OAuth2AuthorizedClientService.class));
        String longEmail = "averylongemailprefix12345@example.com";
        when(userRepository.findByEmail(longEmail)).thenReturn(Optional.empty());
        when(userRepository.findByUsername("averylongemailprefix")).thenReturn(Optional.of(new User()));
        when(userRepository.findByUsername("averylongemailprefi1")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(7L);
            return u;
        });

        OAuth2AuthenticationToken auth = oauthToken("google",
                Map.of("sub", "123", "email", longEmail, "email_verified", true), "sub");
        MockHttpServletResponse res = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res, auth);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getUsername()).isEqualTo("averylongemailprefi1");
        assertThat(captor.getValue().getUsername().length()).isBetween(3, 20);
        assertThat(res.getRedirectedUrl()).startsWith("https://app.example.com/oauth/callback?token=");
    }

    @Test
    void githubFetchesVerifiedPrimaryEmailAndNeverSynthesizesGithubAddress() throws Exception {
        OAuth2AuthorizedClientService clientService = mock(OAuth2AuthorizedClientService.class);
        ClientRegistration reg = ClientRegistration.withRegistrationId("github")
                .clientId("cid").clientSecret("sec")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("https://github.com/login/oauth/authorize")
                .tokenUri("https://github.com/login/oauth/access_token")
                .userInfoUri("https://api.github.com/user")
                .userNameAttributeName("login")
                .build();
        OAuth2AccessToken accessToken = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER, "gh-token", Instant.now(), Instant.now().plusSeconds(3600));
        when(clientService.loadAuthorizedClient("github", "octocat"))
                .thenReturn(new OAuth2AuthorizedClient(reg, "octocat", accessToken));

        OAuth2SuccessHandler handler = createHandler(clientService);

        // Case 1: no verified primary email -> rejected, no @github.com created
        doReturn(List.of(
                new OAuth2SuccessHandler.GithubEmail("fake@example.com", true, false),
                new OAuth2SuccessHandler.GithubEmail("secondary@example.com", false, true)
        )).when(handler).fetchGithubEmails("gh-token");

        OAuth2AuthenticationToken auth = oauthToken("github",
                Map.of("login", "octocat", "email", "untrusted@example.com"), "login");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res1, auth);

        assertThat(res1.getRedirectedUrl()).isEqualTo("https://app.example.com/oauth/callback?error=verified_email_required");
        verify(userRepository, never()).findByEmail("octocat@github.com");
        verify(userRepository, never()).save(any());

        // Case 2: verified primary email -> creates user with verified email
        doReturn(List.of(
                new OAuth2SuccessHandler.GithubEmail("secondary@example.com", false, true),
                new OAuth2SuccessHandler.GithubEmail("real@example.com", true, true)
        )).when(handler).fetchGithubEmails("gh-token");
        when(userRepository.findByEmail("real@example.com")).thenReturn(Optional.empty());
        when(userRepository.findByUsername("real")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(8L);
            return u;
        });

        MockHttpServletResponse res2 = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res2, auth);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getEmail()).isEqualTo("real@example.com");
        assertThat(captor.getValue().getProvider()).isEqualTo("GITHUB");
        assertThat(res2.getRedirectedUrl()).startsWith("https://app.example.com/oauth/callback?token=");
    }

    @Test
    void oauthLoginMatchingLocalAccountClearsPasswordUpdatesProviderAndRevokesOldJwt() throws Exception {
        User localUser = new User();
        localUser.setId(10L);
        localUser.setUsername("victim");
        localUser.setEmail("victim@example.com");
        localUser.setPassword("$2a$10$attacker-password-hash");
        localUser.setProvider("LOCAL");
        localUser.setTokenVersion(0);

        String preTakeoverJwt = jwtService.createToken(Map.of("userId", 10L, "tokenVersion", 0), "victim");

        when(userRepository.findByEmail("victim@example.com")).thenReturn(Optional.of(localUser));
        when(userRepository.findById(10L)).thenReturn(Optional.of(localUser));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        OAuth2SuccessHandler handler = createHandler(mock(OAuth2AuthorizedClientService.class));
        OAuth2AuthenticationToken auth = oauthToken("google",
                Map.of("sub", "999", "email", "victim@example.com", "email_verified", true), "sub");
        MockHttpServletResponse res = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res, auth);

        verify(userRepository).save(localUser);
        assertThat(localUser.getPassword()).isNull();
        assertThat(localUser.getProvider()).isEqualTo("GOOGLE");
        assertThat(localUser.getTokenVersion()).isEqualTo(1);

        String redirectUrl = res.getRedirectedUrl();
        assertThat(redirectUrl).startsWith("https://app.example.com/oauth/callback?token=");
        String newToken = java.net.URLDecoder.decode(
                redirectUrl.substring(redirectUrl.indexOf("token=") + 6),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(jwtService.extractTokenVersion(newToken)).isEqualTo(1);

        // Old JWT minted before OAuth link is now rejected
        JwtAuthFilter filter = new JwtAuthFilter(jwtService, userRepository);
        MockHttpServletRequest oldReq = new MockHttpServletRequest();
        oldReq.addHeader("Authorization", "Bearer " + preTakeoverJwt);
        filter.doFilter(oldReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // Newly issued OAuth JWT is accepted
        MockHttpServletRequest newReq = new MockHttpServletRequest();
        newReq.addHeader("Authorization", "Bearer " + newToken);
        filter.doFilter(newReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("victim");
    }

    @Test
    void oauthLoginMatchingExistingOAuthAccountKeepsTokenVersion() throws Exception {
        User oauthUser = new User();
        oauthUser.setId(11L);
        oauthUser.setUsername("guser");
        oauthUser.setEmail("guser@example.com");
        oauthUser.setPassword(null);
        oauthUser.setProvider("GOOGLE");
        oauthUser.setTokenVersion(2);

        when(userRepository.findByEmail("guser@example.com")).thenReturn(Optional.of(oauthUser));

        OAuth2SuccessHandler handler = createHandler(mock(OAuth2AuthorizedClientService.class));
        OAuth2AuthenticationToken auth = oauthToken("google",
                Map.of("sub", "1000", "email", "guser@example.com", "email_verified", true), "sub");
        MockHttpServletResponse res = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), res, auth);

        verify(userRepository, never()).save(any());
        assertThat(oauthUser.getTokenVersion()).isEqualTo(2);
    }
}
