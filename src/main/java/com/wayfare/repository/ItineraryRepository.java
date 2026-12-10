package com.wayfare.repository;

import com.wayfare.entity.Itinerary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ItineraryRepository extends JpaRepository<Itinerary, Long> {

    long countByCreatedAtAfter(LocalDateTime dateTime);

    long countByStatus(String status);

    long countByCreatorId(Long creatorId);

    @Query("SELECT COUNT(i) FROM Itinerary i WHERE i.creator.id = :creatorId AND (i.status IS NULL OR UPPER(i.status) NOT IN ('CANCELLED', 'CANCELED', 'DRAFT'))")
    long countQualifyingByCreatorId(@Param("creatorId") Long creatorId);

    @Query("SELECT i FROM Itinerary i LEFT JOIN FETCH i.creator WHERE i.creator = :creator ORDER BY i.createdAt DESC")
    List<Itinerary> findByCreatorOrderByCreatedAtDesc(@Param("creator") com.wayfare.entity.User creator);

    @Query("SELECT i FROM Itinerary i LEFT JOIN FETCH i.creator WHERE i.creator.email = :email ORDER BY i.createdAt DESC")
    List<Itinerary> findByCreatorEmailOrderByCreatedAtDesc(@Param("email") String email);

    @Query("SELECT i FROM Itinerary i LEFT JOIN FETCH i.creator ORDER BY i.createdAt DESC")
    List<Itinerary> findAllWithCreator();

    @Query("SELECT COUNT(i) FROM Itinerary i WHERE i.isPublic = true OR i.isPublic IS NULL")
    long countPublic();

    @Query("SELECT i FROM Itinerary i LEFT JOIN FETCH i.creator WHERE i.isPublic = true OR i.isPublic IS NULL ORDER BY i.createdAt DESC")
    List<Itinerary> findPublicWithCreator();

    @Query(value = "SELECT i FROM Itinerary i LEFT JOIN FETCH i.creator WHERE i.isPublic = true OR i.isPublic IS NULL",
            countQuery = "SELECT COUNT(i) FROM Itinerary i WHERE i.isPublic = true OR i.isPublic IS NULL")
    Page<Itinerary> findPublicPage(Pageable pageable);

    @Query(value = "SELECT DISTINCT i FROM Itinerary i WHERE i.creator.id = :userId "
            + "OR EXISTS (SELECT 1 FROM ItineraryMember m WHERE m.itinerary = i AND m.user.id = :userId)",
            countQuery = "SELECT COUNT(DISTINCT i) FROM Itinerary i WHERE i.creator.id = :userId "
                    + "OR EXISTS (SELECT 1 FROM ItineraryMember m WHERE m.itinerary = i AND m.user.id = :userId)")
    Page<Itinerary> findOwnedOrMemberPage(@Param("userId") Long userId, Pageable pageable);

    @Query(value = "SELECT DISTINCT i FROM Itinerary i WHERE i.isPublic = true OR i.isPublic IS NULL "
            + "OR i.creator.id = :userId "
            + "OR EXISTS (SELECT 1 FROM ItineraryMember m WHERE m.itinerary = i AND m.user.id = :userId)",
            countQuery = "SELECT COUNT(DISTINCT i) FROM Itinerary i WHERE i.isPublic = true OR i.isPublic IS NULL "
                    + "OR i.creator.id = :userId "
                    + "OR EXISTS (SELECT 1 FROM ItineraryMember m WHERE m.itinerary = i AND m.user.id = :userId)")
    Page<Itinerary> findPublicOwnedOrMemberPage(@Param("userId") Long userId, Pageable pageable);

    @Query("SELECT MONTH(i.createdAt) as month, YEAR(i.createdAt) as year, COUNT(i) as count " +
           "FROM Itinerary i WHERE i.createdAt >= :startDate " +
           "GROUP BY YEAR(i.createdAt), MONTH(i.createdAt) ORDER BY year, month")
    List<Object[]> countItinerariesByMonth(@Param("startDate") LocalDateTime startDate);

    @Query("SELECT i.destination, COUNT(i) as cnt FROM Itinerary i GROUP BY i.destination ORDER BY cnt DESC")
    List<Object[]> findTopDestinations(org.springframework.data.domain.Pageable pageable);
}
