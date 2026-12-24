package com.threadly.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.threadly.entity.User;
import com.threadly.exception.ApiException;
import com.threadly.repository.PostRepository;
import com.threadly.repository.TagRepository;
import com.threadly.repository.UserRepository;
import com.threadly.dto.UpdateProfileRequest;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ValidationAndUploadTest {

    @Test
    void imageUploadRejectsNonImageOversizedAndSpoofedFiles() throws Exception {
        Cloudinary cloudinary = mock(Cloudinary.class);
        Uploader uploader = mock(Uploader.class);
        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.upload(any(byte[].class), any(Map.class)))
                .thenReturn(Map.of("secure_url", "https://res.cloudinary.com/demo/image/upload/ok.png"));

        ImageUploadService service = new ImageUploadService();
        ReflectionTestUtils.setField(service, "cloudinary", cloudinary);

        // SVG rejected
        MockMultipartFile svg = new MockMultipartFile("image", "x.svg", "image/svg+xml", "<svg></svg>".getBytes());
        assertThatThrownBy(() -> service.uploadImage(svg)).isInstanceOf(ApiException.class);

        // Spoofed content-type (text bytes labeled image/png)
        MockMultipartFile spoofed = new MockMultipartFile("image", "fake.png", "image/png", "not actually a png file".getBytes());
        assertThatThrownBy(() -> service.uploadImage(spoofed)).isInstanceOf(ApiException.class);

        // Over 5 MB rejected
        byte[] tooBig = new byte[(int) ImageUploadService.MAX_IMAGE_BYTES + 1];
        tooBig[0] = (byte) 0xFF;
        tooBig[1] = (byte) 0xD8;
        tooBig[2] = (byte) 0xFF;
        MockMultipartFile oversized = new MockMultipartFile("image", "big.jpg", "image/jpeg", tooBig);
        assertThatThrownBy(() -> service.uploadImage(oversized)).isInstanceOf(ApiException.class);

        // Valid PNG accepted
        byte[] pngBytes = new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D
        };
        MockMultipartFile validPng = new MockMultipartFile("image", "ok.png", "image/png", pngBytes);
        assertThat(service.uploadImage(validPng)).isEqualTo("https://res.cloudinary.com/demo/image/upload/ok.png");
    }

    @Test
    void profileUpdateRejectsDuplicateAndShortUsernames() {
        UserRepository userRepository = mock(UserRepository.class);
        User current = new User();
        current.setId(1L);
        current.setUsername("alice");
        User existing = new User();
        existing.setId(2L);
        existing.setUsername("takenname");

        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(current));
        when(userRepository.findByUsername("takenname")).thenReturn(Optional.of(existing));

        UserService service = new UserService();
        ReflectionTestUtils.setField(service, "userRepository", userRepository);

        UpdateProfileRequest dup = new UpdateProfileRequest();
        dup.setUsername("takenname");
        assertThatThrownBy(() -> service.updateProfile("alice", dup))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("already in use");

        UpdateProfileRequest tooShort = new UpdateProfileRequest();
        tooShort.setUsername("ab");
        assertThatThrownBy(() -> service.updateProfile("alice", tooShort))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void searchRejectsBlankOrOverlongQueriesAndUsesTop20Queries() {
        UserRepository userRepo = mock(UserRepository.class);
        PostRepository postRepo = mock(PostRepository.class);
        TagRepository tagRepo = mock(TagRepository.class);
        when(userRepo.findTop20ByUsernameContainingIgnoreCase("java")).thenReturn(List.of());
        when(postRepo.findTop20ByTitleContainingIgnoreCaseOrContentContainingIgnoreCase("java", "java")).thenReturn(List.of());
        when(tagRepo.findTop10ByNameContainingIgnoreCase("java")).thenReturn(List.of());

        SearchService service = new SearchService();
        ReflectionTestUtils.setField(service, "userRepository", userRepo);
        ReflectionTestUtils.setField(service, "postRepository", postRepo);
        ReflectionTestUtils.setField(service, "tagRepository", tagRepo);

        assertThatThrownBy(() -> service.search("   ")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.search("a".repeat(101))).isInstanceOf(ApiException.class);

        service.search(" java ");
        verify(userRepo).findTop20ByUsernameContainingIgnoreCase("java");
        verify(postRepo).findTop20ByTitleContainingIgnoreCaseOrContentContainingIgnoreCase("java", "java");
        verify(tagRepo).findTop10ByNameContainingIgnoreCase("java");
    }

    @SuppressWarnings("unchecked")
    @Test
    void trendingTagsCapsLimitAt50() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.reverseRange("trending:tags", 0, 49)).thenReturn(Set.of("java"));

        TagService service = new TagService();
        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);

        assertThat(service.getTrendingTags(500)).containsExactly("java");
        verify(zset).reverseRange(eq("trending:tags"), eq(0L), eq(49L));
    }
}
