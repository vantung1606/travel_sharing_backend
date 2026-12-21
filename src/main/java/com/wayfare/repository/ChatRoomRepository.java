package com.wayfare.repository;

import com.wayfare.entity.ChatRoom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {

    Optional<ChatRoom> findByItineraryId(Long itineraryId);

    List<ChatRoom> findAllByItineraryId(Long itineraryId);

    @Query("SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END FROM ChatRoom r JOIN ChatMember m ON m.chatRoom = r WHERE r.itinerary.id = :itineraryId AND m.user.id = :userId")
    boolean existsUserInLinkedRoom(@Param("itineraryId") Long itineraryId, @Param("userId") Long userId);

    @Query("SELECT r FROM ChatRoom r JOIN ChatMember m ON m.chatRoom = r WHERE m.user.id = :userId ORDER BY r.updatedAt DESC")
    List<ChatRoom> findRoomsByUserId(@Param("userId") Long userId);

    @Query("SELECT r FROM ChatRoom r WHERE r.type = 'DIRECT' AND " +
           "(SELECT COUNT(m) FROM ChatMember m WHERE m.chatRoom = r) = 2 AND " +
           "EXISTS (SELECT 1 FROM ChatMember m1 WHERE m1.chatRoom = r AND m1.user.id = :user1Id) AND " +
           "EXISTS (SELECT 1 FROM ChatMember m2 WHERE m2.chatRoom = r AND m2.user.id = :user2Id)")
    List<ChatRoom> findDirectRoomBetweenUsers(@Param("user1Id") Long user1Id, @Param("user2Id") Long user2Id);
    @Modifying
    @Query("UPDATE ChatRoom c SET c.itinerary = null WHERE c.itinerary.id = :itineraryId")
    void unlinkItinerary(@Param("itineraryId") Long itineraryId);
}
