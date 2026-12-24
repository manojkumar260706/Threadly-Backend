package com.threadly;

import com.cloudinary.Cloudinary;
import com.threadly.dto.SearchResponse;
import com.threadly.dto.UserProfileResponse;
import com.threadly.entity.Comment;
import com.threadly.entity.Follow;
import com.threadly.entity.Notification;
import com.threadly.entity.Post;
import com.threadly.entity.PostVote;
import com.threadly.entity.Tag;
import com.threadly.entity.User;
import com.threadly.repository.CommentRepository;
import com.threadly.repository.FollowRepository;
import com.threadly.repository.NotificationRepository;
import com.threadly.repository.PostRepository;
import com.threadly.repository.PostVoteRepository;
import com.threadly.repository.TagRepository;
import com.threadly.repository.UserRepository;
import com.threadly.service.PostService;
import com.threadly.service.SearchService;
import com.threadly.service.UserService;
import com.threadly.service.VoteService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class BugFixesIntegrationTest {

    @MockBean
    private RedisConnectionFactory redisConnectionFactory;

    @MockBean
    private StringRedisTemplate stringRedisTemplate;

    @MockBean
    private Cloudinary cloudinary;

    @Autowired private UserRepository userRepository;
    @Autowired private PostRepository postRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private PostVoteRepository postVoteRepository;
    @Autowired private FollowRepository followRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private TagRepository tagRepository;

    @Autowired private VoteService voteService;
    @Autowired private UserService userService;
    @Autowired private PostService postService;
    @Autowired private SearchService searchService;
    @Autowired private EntityManager entityManager;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUpRedisMock() {
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
    }

    private User saveUser(String username, String email) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(email);
        u.setProvider("LOCAL");
        return userRepository.save(u);
    }

    private Post savePost(User author, String title, String content, Set<Tag> tags) {
        Post p = new Post();
        p.setAuthor(author);
        p.setTitle(title);
        p.setContent(content);
        if (tags != null) {
            p.setTags(tags);
        }
        return postRepository.save(p);
    }

    @Test
    void upvoteNotificationNamesVoterNotAuthor() {
        User author = saveUser("author1", "author1@example.com");
        User voter = saveUser("voter1", "voter1@example.com");
        Post post = savePost(author, "Hello", "World", null);

        voteService.vote(post.getId(), voter.getUsername(), VoteType.UP);

        List<Notification> notifications = notificationRepository.findByRecipientOrderByCreatedAtDesc(author);
        assertThat(notifications).hasSize(1);
        assertThat(notifications.get(0).getMessage()).isEqualTo("voter1 up voted your post");
    }

    @Test
    void selfUpvoteDoesNotNotifyAuthor() {
        User author = saveUser("author2", "author2@example.com");
        Post post = savePost(author, "Hello", "World", null);

        voteService.vote(post.getId(), author.getUsername(), VoteType.UP);

        List<Notification> notifications = notificationRepository.findByRecipientOrderByCreatedAtDesc(author);
        assertThat(notifications).isEmpty();
    }

    @Test
    void getUserProfileAndSearchReturnAccurateFollowStateAndCounts() {
        User alice = saveUser("alice", "alice@example.com");
        User bob = saveUser("bob", "bob@example.com");
        User carol = saveUser("carol", "carol@example.com");

        // alice -> bob, carol -> bob, bob -> carol (bob has 2 followers, 1 following)
        followRepository.save(Follow.builder().follower(alice).following(bob).createdAt(LocalDateTime.now()).build());
        followRepository.save(Follow.builder().follower(carol).following(bob).createdAt(LocalDateTime.now()).build());
        followRepository.save(Follow.builder().follower(bob).following(carol).createdAt(LocalDateTime.now()).build());

        UserProfileResponse bobFromAlice = userService.getUserProfileByUsername("alice", "bob");
        assertThat(bobFromAlice.getFollowersCount()).isEqualTo(2);
        assertThat(bobFromAlice.getFollowingCount()).isEqualTo(1);
        assertThat(bobFromAlice.isFollowing()).isTrue();

        UserProfileResponse aliceFromBob = userService.getUserProfileByUsername("bob", "alice");
        assertThat(aliceFromBob.getFollowersCount()).isEqualTo(0);
        assertThat(aliceFromBob.getFollowingCount()).isEqualTo(1);
        assertThat(aliceFromBob.isFollowing()).isFalse();

        SearchResponse search = searchService.search("bob");
        assertThat(search.getUserProfiles()).hasSize(1);
        assertThat(search.getUserProfiles().get(0).getFollowersCount()).isEqualTo(2);
        assertThat(search.getUserProfiles().get(0).getFollowingCount()).isEqualTo(1);
    }

    @Test
    void deletePostWithVotesTagsAndNestedCommentsSucceeds() {
        User author = saveUser("delauthor", "delauthor@example.com");
        User other = saveUser("delother", "delother@example.com");
        Tag tag = tagRepository.save(new Tag("java"));
        Post post = savePost(author, "Post", "Content #java", Set.of(tag));

        PostVote vote = new PostVote();
        vote.setPost(post);
        vote.setUser(other);
        vote.setVoteType(VoteType.UP);
        postVoteRepository.save(vote);

        Comment parent = new Comment();
        parent.setPost(post);
        parent.setAuthor(other);
        parent.setContent("Parent comment");
        parent = commentRepository.save(parent);

        Comment reply = new Comment();
        reply.setPost(post);
        reply.setAuthor(author);
        reply.setParent(parent);
        reply.setContent("Reply comment");
        commentRepository.save(reply);

        entityManager.flush();
        entityManager.clear();

        postService.delete(post.getId(), author.getUsername());
        entityManager.flush();

        assertThat(postRepository.findById(post.getId())).isEmpty();
        assertThat(commentRepository.findAll()).isEmpty();
        assertThat(postVoteRepository.findAll()).isEmpty();
    }

    @Test
    void deleteUserWithRelatedRowsSucceeds() {
        User doomed = saveUser("doomed", "doomed@example.com");
        User survivor = saveUser("survivor", "survivor@example.com");
        Tag tag = tagRepository.save(new Tag("spring"));

        Post doomedPost = savePost(doomed, "Doomed Post", "Body #spring", Set.of(tag));
        Post survivorPost = savePost(survivor, "Survivor Post", "Body", null);

        PostVote voteOnDoomedPost = new PostVote();
        voteOnDoomedPost.setPost(doomedPost);
        voteOnDoomedPost.setUser(survivor);
        voteOnDoomedPost.setVoteType(VoteType.UP);
        postVoteRepository.save(voteOnDoomedPost);

        PostVote doomedVoteOnSurvivor = new PostVote();
        doomedVoteOnSurvivor.setPost(survivorPost);
        doomedVoteOnSurvivor.setUser(doomed);
        doomedVoteOnSurvivor.setVoteType(VoteType.DOWN);
        postVoteRepository.save(doomedVoteOnSurvivor);

        Comment survivorCommentOnDoomed = new Comment();
        survivorCommentOnDoomed.setPost(doomedPost);
        survivorCommentOnDoomed.setAuthor(survivor);
        survivorCommentOnDoomed.setContent("On doomed post");
        commentRepository.save(survivorCommentOnDoomed);

        Comment doomedCommentOnSurvivor = new Comment();
        doomedCommentOnSurvivor.setPost(survivorPost);
        doomedCommentOnSurvivor.setAuthor(doomed);
        doomedCommentOnSurvivor.setContent("Doomed comment");
        doomedCommentOnSurvivor = commentRepository.save(doomedCommentOnSurvivor);

        Comment survivorReply = new Comment();
        survivorReply.setPost(survivorPost);
        survivorReply.setAuthor(survivor);
        survivorReply.setParent(doomedCommentOnSurvivor);
        survivorReply.setContent("Reply to doomed comment");
        commentRepository.save(survivorReply);

        followRepository.save(Follow.builder().follower(doomed).following(survivor).createdAt(LocalDateTime.now()).build());
        followRepository.save(Follow.builder().follower(survivor).following(doomed).createdAt(LocalDateTime.now()).build());

        Notification n = new Notification();
        n.setRecipient(doomed);
        n.setMessage("Hi");
        n.setCreatedAt(LocalDateTime.now());
        notificationRepository.save(n);

        entityManager.flush();
        entityManager.clear();

        userService.delete(doomed.getUsername());
        entityManager.flush();

        assertThat(userRepository.findByUsername("doomed")).isEmpty();
        assertThat(userRepository.findByUsername("survivor")).isPresent();
        assertThat(postRepository.findById(doomedPost.getId())).isEmpty();
        assertThat(postRepository.findById(survivorPost.getId())).isPresent();
        assertThat(commentRepository.findByPost(survivorPost)).hasSize(1);
        assertThat(commentRepository.findByPost(survivorPost).get(0).getParent()).isNull();
        assertThat(followRepository.findAll()).isEmpty();
        assertThat(postVoteRepository.findAll()).isEmpty();
        assertThat(notificationRepository.findAll()).isEmpty();
    }
}
