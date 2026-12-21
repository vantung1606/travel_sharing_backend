package com.wayfare.repository;

import com.wayfare.entity.ChatMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    List<ChatMessage> findByChatRoomIdOrderByCreatedAtAsc(Long roomId);

    List<ChatMessage> findByChatRoomIdOrderByCreatedAtDesc(Long roomId, Pageable pageable);

    @Query("SELECT m FROM ChatMessage m JOIN FETCH m.sender WHERE m.chatRoom.id = :roomId ORDER BY m.createdAt DESC")
    List<ChatMessage> findRecentWithSender(@Param("roomId") Long roomId, Pageable pageable);

    Optional<ChatMessage> findTop1ByChatRoomIdOrderByCreatedAtDesc(Long roomId);

    @Query("SELECT COUNT(m) FROM ChatMessage m WHERE m.chatRoom.id = :roomId AND (:lastReadId IS NULL OR m.id > :lastReadId)")
    long countUnreadMessages(@Param("roomId") Long roomId, @Param("lastReadId") Long lastReadId);

    void deleteByChatRoomId(Long roomId);

    @Query("SELECT CASE WHEN COUNT(msg) > 0 THEN true ELSE false END FROM ChatMessage msg JOIN ChatMember cm ON cm.chatRoom = msg.chatRoom WHERE cm.user.id = :userId AND msg.messageType = 'ITINERARY' AND (msg.content LIKE CONCAT('%\"id\":', :itineraryId, ',%') OR msg.content LIKE CONCAT('%\"id\":', :itineraryId, '}%'))")
    boolean existsSharedItineraryInUserRooms(@Param("itineraryId") Long itineraryId, @Param("userId") Long userId);
}
