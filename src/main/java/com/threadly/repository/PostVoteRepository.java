package com.threadly.repository;

import com.threadly.entity.Post;
import com.threadly.entity.PostVote;
import com.threadly.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface PostVoteRepository extends JpaRepository<PostVote, Long> {
    Optional<PostVote> findByPost_IdAndUser_Id(Long postId, Long userId);

    Optional<PostVote> findByPost_IdAndUser_Username(Long postId, String username);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM PostVote v WHERE v.post = :post")
    void deleteByPost(@Param("post") Post post);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM PostVote v WHERE v.user = :user")
    void deleteByUser(@Param("user") User user);
}
