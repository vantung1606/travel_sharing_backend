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

    @Query("SELECT DISTINCT p FROM Post p LEFT JOIN FETCH p.author LEFT JOIN FETCH p.itinerary WHERE p.status = :status ORDER BY p.createdAt DESC")
    List<Post> findByStatusOrderByCreatedAtDesc(@Param("status") String status);

    long countByStatus(String status);

    long countByAuthorId(Long authorId);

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
}
