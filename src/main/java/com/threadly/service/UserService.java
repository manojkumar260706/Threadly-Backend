package com.threadly.service;

import com.threadly.dto.UpdateProfileRequest;
import com.threadly.dto.UserProfileResponse;
import com.threadly.entity.User;
import com.threadly.exception.ApiException;
import com.threadly.repository.CommentRepository;
import com.threadly.repository.FollowRepository;
import com.threadly.repository.NotificationRepository;
import com.threadly.repository.PostRepository;
import com.threadly.repository.PostVoteRepository;
import com.threadly.repository.UserRepository;
import com.threadly.entity.Post;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class UserService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ImageUploadService imageUploadService;

    @Autowired
    private FollowRepository followRepository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private CommentRepository commentRepository;

    @Autowired
    private PostVoteRepository postVoteRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Transactional
    public void updateProfile(String currentName, UpdateProfileRequest request) {
        User user = userRepository.findByUsername(currentName).orElseThrow(() -> new ApiException("User not found"));

        if (request.getUsername() != null && !request.getUsername().isBlank()) {
            String newUsername = request.getUsername().trim();
            if (newUsername.length() < 3 || newUsername.length() > 20) {
                throw new ApiException("Username must be between 3 and 20 characters");
            }
            if (!newUsername.equals(user.getUsername()) && userRepository.findByUsername(newUsername).isPresent()) {
                throw new ApiException("Username is already in use");
            }
            user.setUsername(newUsername);
        }

        if (request.getBio() != null) {
            user.setBio(request.getBio());
        }

        MultipartFile image = request.getImage();
        if (image != null && !image.isEmpty()) {
            String url = imageUploadService.uploadImage(image);
            user.setProfileImageUrl(url);
        }

        userRepository.save(user);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getUserProfileByUsername(String currentUser, String targetUser) {
        User current = userRepository.findByUsername(currentUser).orElseThrow(() -> new ApiException("Current user not found"));
        User target = userRepository.findByUsername(targetUser).orElseThrow(() -> new ApiException("Target user not found"));

        long followers = followRepository.countByFollowing_Id(target.getId());
        long following = followRepository.countByFollower_Id(target.getId());

        boolean isFollowing = followRepository.existsByFollowerAndFollowing(current, target);

        return new UserProfileResponse(
                target.getId(),
                target.getUsername(),
                target.getBio(),
                target.getProfileImageUrl(),
                followers,
                following,
                isFollowing
        );
    }

    @Transactional
    public void delete(String username) {
        User user = userRepository.findByUsername(username).orElseThrow(() -> new ApiException("User not found"));

        notificationRepository.deleteByRecipient(user);
        followRepository.deleteAllByUser(user);
        postVoteRepository.deleteByUser(user);

        List<Post> authoredPosts = postRepository.findByAuthorId(user.getId());
        for (Post post : authoredPosts) {
            postVoteRepository.deleteByPost(post);
            commentRepository.clearParentByPost(post);
            commentRepository.deleteByPost(post);
            post.getTags().clear();
            postRepository.delete(post);
        }

        commentRepository.clearParentByParentAuthor(user);
        commentRepository.deleteByAuthor(user);

        userRepository.delete(user);
    }
}
