package com.threadly.repository;

import com.threadly.entity.Comment;
import com.threadly.entity.Post;
import com.threadly.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface CommentRepository extends JpaRepository<Comment, Long> {

    List<Comment> findByPost(Post post);
    List<Comment> findByPostIdAndParentIsNullOrderByCreatedAtDesc(Long postId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Comment c SET c.parent = null WHERE c.post = :post")
    void clearParentByPost(@Param("post") Post post);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Comment c WHERE c.post = :post")
    void deleteByPost(@Param("post") Post post);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Comment c SET c.parent = null WHERE c.parent.author = :author")
    void clearParentByParentAuthor(@Param("author") User author);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Comment c WHERE c.author = :author")
    void deleteByAuthor(@Param("author") User author);

    long countByPost(Post post);
}
