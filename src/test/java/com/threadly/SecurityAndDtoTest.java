package com.threadly;

import com.cloudinary.Cloudinary;
import com.threadly.entity.Notification;
import com.threadly.entity.User;
import com.threadly.repository.NotificationRepository;
import com.threadly.repository.UserRepository;
import com.threadly.service.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SecurityAndDtoTest {

    @MockBean
    private RedisConnectionFactory redisConnectionFactory;

    @MockBean
    private StringRedisTemplate stringRedisTemplate;

    @MockBean
    private Cloudinary cloudinary;

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private JwtService jwtService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUpRedis() {
        when(stringRedisTemplate.opsForValue()).thenReturn(mock(ValueOperations.class));
        when(stringRedisTemplate.opsForZSet()).thenReturn(mock(ZSetOperations.class));
    }

    private User createUser(String username, String email) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(email);
        u.setPassword("secret-hash");
        u.setProvider("LOCAL");
        return userRepository.save(u);
    }

    @Test
    void healthEndpointReturns200WithoutTouchingRedis() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void testEndpointRemovedAndUnauthenticatedFeedReturns401NotRedirect() throws Exception {
        mockMvc.perform(get("/test/"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/posts"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/posts/feed/following"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/notifications"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicReadEndpointsStayAccessible() throws Exception {
        mockMvc.perform(get("/posts/feed/trending"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/posts/1/comment"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/tags/trending"))
                .andExpect(status().isOk());

        // Missing tag returns 400 ApiException (not 401), confirming route is public
        mockMvc.perform(get("/posts/tags/missing").param("page", "0").param("size", "10"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createPostReturnsDtoWithoutSensitiveUserFields() throws Exception {
        User user = createUser("poster1", "poster1@example.com");
        String token = jwtService.createToken(Map.of("userId", user.getId(), "tokenVersion", user.getTokenVersion()), user.getUsername());

        mockMvc.perform(multipart("/posts")
                        .param("title", "Test Title")
                        .param("content", "Hello world")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.title").value("Test Title"))
                .andExpect(jsonPath("$.author").value("poster1"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.tags").doesNotExist());
    }

    @Test
    void getNotificationsReturnsDtoWithoutRecipientEntity() throws Exception {
        User user = createUser("notifuser", "notif@example.com");
        Notification n = new Notification();
        n.setRecipient(user);
        n.setMessage("alice followed you.");
        n.setCreatedAt(LocalDateTime.now());
        notificationRepository.save(n);

        String token = jwtService.createToken(Map.of("userId", user.getId(), "tokenVersion", user.getTokenVersion()), user.getUsername());

        mockMvc.perform(get("/notifications")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").isNumber())
                .andExpect(jsonPath("$[0].message").value("alice followed you."))
                .andExpect(jsonPath("$[0].read").value(false))
                .andExpect(jsonPath("$[0].recipient").doesNotExist());
    }

    @Test
    void commentAndProfileUpdateValidationRejectsInvalidInput() throws Exception {
        User user = createUser("valuser", "valuser@example.com");
        String token = jwtService.createToken(Map.of("userId", user.getId(), "tokenVersion", user.getTokenVersion()), user.getUsername());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/posts/1/comment")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"   \"}")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        mockMvc.perform(multipart("/users/me")
                        .with(req -> {
                            req.setMethod("PUT");
                            return req;
                        })
                        .param("username", "ab")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchControllerMappedAtSearchWithoutDoubleApiPrefix() throws Exception {
        User user = createUser("searchuser", "searchuser@example.com");
        String token = jwtService.createToken(Map.of("userId", user.getId(), "tokenVersion", user.getTokenVersion()), user.getUsername());

        mockMvc.perform(get("/search").param("q", "searchuser")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userProfiles[0].username").value("searchuser"));
    }

    @Test
    void passwordLoginRejectsOAuthAccountWithNullPassword() throws Exception {
        User oauthUser = new User();
        oauthUser.setUsername("oauthonly");
        oauthUser.setEmail("oauthonly@example.com");
        oauthUser.setPassword(null);
        oauthUser.setProvider("GOOGLE");
        userRepository.save(oauthUser);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/auth/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"oauthonly\",\"password\":\"anything\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid credentials"));
    }
}
