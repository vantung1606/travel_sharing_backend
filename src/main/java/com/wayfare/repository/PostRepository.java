package com.wayfare.repository;

import com.wayfare.entity.Post;
import com.wayfare.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface PostRepository extends JpaRepository<Post, Long> {

    List<Post> findByAuthorOrderByCreatedAtDesc(User author);

    long countByCreatedAtAfter(LocalDateTime dateTime);

    @Query("SELECT MONTH(p.createdAt) as month, YEAR(p.createdAt) as year, COUNT(p) as count " +
           "FROM Post p WHERE p.createdAt >= :startDate " +
           "GROUP BY YEAR(p.createdAt), MONTH(p.createdAt) ORDER BY year, month")
    List<Object[]> countPostsByMonth(@Param("startDate") LocalDateTime startDate);

    @Query("SELECT SUM(p.likeCount) FROM Post p")
    Long sumAllLikes();

    @Query("SELECT SUM(p.commentCount) FROM Post p")
    Long sumAllComments();

    long countByVisibilityAndStatus(String visibility, String status);

    @Query("SELECT SUM(p.likeCount) FROM Post p WHERE p.visibility = 'PUBLIC' AND p.status = 'ACTIVE'")
    Long sumPublicActiveLikes();

    @Query("SELECT SUM(p.commentCount) FROM Post p WHERE p.visibility = 'PUBLIC' AND p.status = 'ACTIVE'")
    Long sumPublicActiveComments();

    @Query("SELECT DISTINCT p FROM Post p LEFT JOIN FETCH p.author LEFT JOIN FETCH p.itinerary WHERE p.status = :status ORDER BY p.createdAt DESC")
    List<Post> findByStatusOrderByCreatedAtDesc(@Param("status") String status);

    @Query(value = "SELECT DISTINCT p FROM Post p LEFT JOIN FETCH p.author LEFT JOIN FETCH p.itinerary " +
            "WHERE p.status = 'ACTIVE' AND p.visibility = 'PUBLIC' " +
            "ORDER BY p.likeCount DESC, p.createdAt DESC")
    List<Post> findPublicActiveHighlights(org.springframework.data.domain.Pageable pageable);

    @Query(value = "SELECT DISTINCT p FROM Post p LEFT JOIN FETCH p.author LEFT JOIN FETCH p.itinerary " +
            "WHERE p.status = 'ACTIVE' AND (" +
            " p.visibility = 'PUBLIC' " +
            " OR (:viewerId IS NOT NULL AND p.author.id = :viewerId) " +
            " OR (p.visibility = 'FRIENDS' AND :viewerId IS NOT NULL " +
            "     AND EXISTS (SELECT 1 FROM UserFollow f1 WHERE f1.follower.id = :viewerId AND f1.following.id = p.author.id) " +
            "     AND EXISTS (SELECT 1 FROM UserFollow f2 WHERE f2.follower.id = p.author.id AND f2.following.id = :viewerId))" +
            ") AND (:keyword IS NULL OR LOWER(p.title) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
            "LOWER(p.author.fullName) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
            "LOWER(p.locationTag) LIKE LOWER(CONCAT('%', :keyword, '%'))) " +
            "AND (:category IS NULL OR LOWER(p.category) LIKE LOWER(CONCAT('%', :category, '%'))) " +
            "AND (:placeId IS NULL OR p.place.id = :placeId) " +
            "ORDER BY p.createdAt DESC",
            countQuery = "SELECT COUNT(p) FROM Post p WHERE p.status = 'ACTIVE' AND (" +
            " p.visibility = 'PUBLIC' " +
            " OR (:viewerId IS NOT NULL AND p.author.id = :viewerId) " +
            " OR (p.visibility = 'FRIENDS' AND :viewerId IS NOT NULL " +
            "     AND EXISTS (SELECT 1 FROM UserFollow f1 WHERE f1.follower.id = :viewerId AND f1.following.id = p.author.id) " +
            "     AND EXISTS (SELECT 1 FROM UserFollow f2 WHERE f2.follower.id = p.author.id AND f2.following.id = :viewerId))" +
            ") AND (:keyword IS NULL OR LOWER(p.title) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
            "LOWER(p.author.fullName) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
            "LOWER(p.locationTag) LIKE LOWER(CONCAT('%', :keyword, '%'))) " +
            "AND (:category IS NULL OR LOWER(p.category) LIKE LOWER(CONCAT('%', :category, '%'))) " +
            "AND (:placeId IS NULL OR p.place.id = :placeId)")
    org.springframework.data.domain.Page<Post> findVisibleCommunityFeed(
            @Param("viewerId") Long viewerId,
            @Param("keyword") String keyword,
            @Param("category") String category,
            @Param("placeId") Long placeId,
            org.springframework.data.domain.Pageable pageable);

    long countByStatus(String status);

    long countByAuthorId(Long authorId);

    long countByAuthorIdAndStatus(Long authorId, String status);

    List<Post> findByReportsCountGreaterThanOrderByReportsCountDesc(Integer count);

    @Query("SELECT DISTINCT p FROM Post p LEFT JOIN FETCH p.author LEFT JOIN FETCH p.itinerary WHERE " +
           "(:keyword IS NULL OR LOWER(p.title) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           "LOWER(p.author.fullName) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           "LOWER(p.locationTag) LIKE LOWER(CONCAT('%', :keyword, '%'))) AND " +
           "(:status IS NULL OR p.status = :status) " +
           "ORDER BY p.createdAt DESC")
    List<Post> searchPosts(@Param("keyword") String keyword, @Param("status") String status);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Post p SET p.sharedPost = null WHERE p.sharedPost.id = :postId")
    void unlinkSharedPost(@Param("postId") Long postId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Post p SET p.itinerary = null WHERE p.itinerary.id = :itineraryId")
    void unlinkItinerary(@Param("itineraryId") Long itineraryId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Post p SET p.likeCount = GREATEST(0, p.likeCount + :delta) WHERE p.id = :postId")
    void updateLikeCount(@Param("postId") Long postId, @Param("delta") int delta);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Post p SET p.commentCount = GREATEST(0, p.commentCount + :delta) WHERE p.id = :postId")
    void updateCommentCount(@Param("postId") Long postId, @Param("delta") int delta);

    @Query("SELECT TRIM(p.locationTag), COUNT(p), MAX(p.images) " +
           "FROM Post p " +
           "WHERE p.status = 'ACTIVE' AND p.visibility = 'PUBLIC' AND p.sharedPost IS NULL " +
           "AND p.locationTag IS NOT NULL AND TRIM(p.locationTag) <> '' " +
           "AND LOWER(TRIM(p.locationTag)) <> 'việt nam' " +
           "GROUP BY TRIM(p.locationTag) " +
           "ORDER BY COUNT(p) DESC")
    List<Object[]> findTopLocationsAllTime(org.springframework.data.domain.Pageable pageable);

    @Query("SELECT a.id, a.fullName, a.handle, a.avatarUrl, COUNT(p) " +
           "FROM Post p JOIN p.author a " +
           "WHERE p.status = 'ACTIVE' AND p.visibility = 'PUBLIC' AND p.sharedPost IS NULL " +
           "AND a.status = 'ACTIVE' AND (a.isLocked IS NULL OR a.isLocked = false) " +
           "GROUP BY a.id, a.fullName, a.handle, a.avatarUrl " +
           "ORDER BY COUNT(p) DESC, COALESCE(SUM(p.likeCount), 0) DESC, MAX(p.createdAt) DESC")
    List<Object[]> findTopCreatorsAllTime(org.springframework.data.domain.Pageable pageable);
}
