package com.threadly.repository;

import com.threadly.entity.Notification;
import com.threadly.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByRecipientOrderByCreatedAtDesc(User user);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Notification n WHERE n.recipient = :user")
    void deleteByRecipient(@Param("user") User user);
}
