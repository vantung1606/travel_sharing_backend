package com.wayfare.repository;

import com.wayfare.entity.Place;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PlaceRepository extends JpaRepository<Place, Long> {

    @Query("SELECT AVG(p.averageRating) FROM Place p WHERE p.averageRating > 0")
    Double findOverallAverageRating();

    @Query("SELECT p FROM Place p ORDER BY p.reviewCount DESC")
    List<Place> findTopPlacesByReviews(org.springframework.data.domain.Pageable pageable);

    @Query("SELECT p FROM Place p ORDER BY p.averageRating DESC")
    List<Place> findTopPlacesByRating(org.springframework.data.domain.Pageable pageable);

    @Query("SELECT p.city, COUNT(p) as cnt FROM Place p GROUP BY p.city ORDER BY cnt DESC")
    List<Object[]> countPlacesByCity();

    @Query("SELECT p FROM Place p LEFT JOIN FETCH p.owner WHERE p.status = :status ORDER BY p.createdAt DESC")
    List<Place> findByStatus(@org.springframework.data.repository.query.Param("status") String status);

    long countByStatus(String status);

    @Query("SELECT p FROM Place p LEFT JOIN FETCH p.owner WHERE p.isFeatured = true AND p.status = 'ACTIVE' ORDER BY p.featuredOrder ASC, p.createdAt DESC")
    List<Place> findFeaturedPlaces();

    List<Place> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);

    default List<Place> searchPlaces(String status, String city, String category, String keyword) {
        return searchPlaces(status, city, category, keyword, null, null, null);
    }

    @Query("SELECT DISTINCT p FROM Place p LEFT JOIN FETCH p.owner WHERE " +
           "(:status IS NULL OR p.status = :status) AND " +
           "(:city IS NULL OR LOWER(p.city) LIKE LOWER(CONCAT('%', :city, '%'))) AND " +
           "(:category IS NULL OR LOWER(p.categoryName) LIKE LOWER(CONCAT('%', :category, '%'))) AND " +
           "(:keyword IS NULL OR LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.description) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.address) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.city) LIKE LOWER(CONCAT('%', :keyword, '%'))) AND " +
           "(:minRating IS NULL OR COALESCE(p.averageRating, 0) >= :minRating) AND " +
           "(:minPrice IS NULL OR COALESCE(p.ticketPrice, 0) >= :minPrice) AND " +
           "(:maxPrice IS NULL OR COALESCE(p.ticketPrice, 0) <= :maxPrice) " +
           "ORDER BY p.id DESC")
    List<Place> searchPlaces(
            @org.springframework.data.repository.query.Param("status") String status,
            @org.springframework.data.repository.query.Param("city") String city,
            @org.springframework.data.repository.query.Param("category") String category,
            @org.springframework.data.repository.query.Param("keyword") String keyword,
            @org.springframework.data.repository.query.Param("minRating") java.math.BigDecimal minRating,
            @org.springframework.data.repository.query.Param("minPrice") java.math.BigDecimal minPrice,
            @org.springframework.data.repository.query.Param("maxPrice") java.math.BigDecimal maxPrice
    );

    /**
     * Phiên bản phân trang của searchPlaces (dùng cho Explore).
     * Giữ LEFT JOIN FETCH owner để tránh N+1 nhưng không dùng DISTINCT/collection fetch
     * nên Hibernate thực hiện LIMIT/OFFSET ngay dưới DB.
     */
    @Query(value = "SELECT p FROM Place p LEFT JOIN FETCH p.owner WHERE " +
           "(:status IS NULL OR p.status = :status) AND " +
           "(:city IS NULL OR LOWER(p.city) LIKE LOWER(CONCAT('%', :city, '%'))) AND " +
           "(:category IS NULL OR LOWER(p.categoryName) LIKE LOWER(CONCAT('%', :category, '%'))) AND " +
           "(:keyword IS NULL OR LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.description) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.address) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.city) LIKE LOWER(CONCAT('%', :keyword, '%'))) AND " +
           "(:minRating IS NULL OR COALESCE(p.averageRating, 0) >= :minRating) AND " +
           "(:minPrice IS NULL OR COALESCE(p.ticketPrice, 0) >= :minPrice) AND " +
           "(:maxPrice IS NULL OR COALESCE(p.ticketPrice, 0) <= :maxPrice) " +
           "ORDER BY p.id DESC",
           countQuery = "SELECT COUNT(p) FROM Place p WHERE " +
           "(:status IS NULL OR p.status = :status) AND " +
           "(:city IS NULL OR LOWER(p.city) LIKE LOWER(CONCAT('%', :city, '%'))) AND " +
           "(:category IS NULL OR LOWER(p.categoryName) LIKE LOWER(CONCAT('%', :category, '%'))) AND " +
           "(:keyword IS NULL OR LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.description) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.address) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(p.city) LIKE LOWER(CONCAT('%', :keyword, '%'))) AND " +
           "(:minRating IS NULL OR COALESCE(p.averageRating, 0) >= :minRating) AND " +
           "(:minPrice IS NULL OR COALESCE(p.ticketPrice, 0) >= :minPrice) AND " +
           "(:maxPrice IS NULL OR COALESCE(p.ticketPrice, 0) <= :maxPrice)")
    Page<Place> searchPlacesPaged(
            @org.springframework.data.repository.query.Param("status") String status,
            @org.springframework.data.repository.query.Param("city") String city,
            @org.springframework.data.repository.query.Param("category") String category,
            @org.springframework.data.repository.query.Param("keyword") String keyword,
            @org.springframework.data.repository.query.Param("minRating") java.math.BigDecimal minRating,
            @org.springframework.data.repository.query.Param("minPrice") java.math.BigDecimal minPrice,
            @org.springframework.data.repository.query.Param("maxPrice") java.math.BigDecimal maxPrice,
            Pageable pageable
    );

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Post p SET p.place = NULL WHERE p.place.id = :placeId")
    void unlinkPostsByPlaceId(@org.springframework.data.repository.query.Param("placeId") Long placeId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE ItineraryDetail id SET id.place = NULL WHERE id.place.id = :placeId")
    void unlinkItineraryDetails(@org.springframework.data.repository.query.Param("placeId") Long placeId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("DELETE FROM Review r WHERE r.place.id = :placeId")
    void deleteReviewsByPlaceId(@org.springframework.data.repository.query.Param("placeId") Long placeId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("DELETE FROM SavedPlace sp WHERE sp.place.id = :placeId")
    void deleteSavedPlacesByPlaceId(@org.springframework.data.repository.query.Param("placeId") Long placeId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("DELETE FROM PlaceImage pi WHERE pi.place.id = :placeId")
    void deletePlaceImagesByPlaceId(@org.springframework.data.repository.query.Param("placeId") Long placeId);
}
