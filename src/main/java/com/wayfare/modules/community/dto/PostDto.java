package com.wayfare.modules.community.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PostDto {
    private Long id;
    private String title;
    private String content;
    private String locationTag;
    private String imageUrl;
    private List<String> images;
    private Integer likeCount;
    private Integer commentCount;
    private Boolean isLiked;
    private Boolean isBookmarked;
    private String category;
    private String status;
    private Integer aiSafetyScore;
    private String aiFlagReason;
    private String badgeText;
    @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", timezone = "Asia/Ho_Chi_Minh")
    private java.time.ZonedDateTime createdAt;
    private String videoUrl;
    private String visibility; // PUBLIC, PRIVATE
    private Boolean commentLocked;
    private String timeAgo;
    private String formattedDate;
    private Boolean isOwner;

    // Author Info
    private Long authorId;
    private String authorName;
    private String authorEmail;
    private String authorHandle;
    private String authorAvatar;
    private String authorRole;
    private String authorTier;

    // Attached Itinerary (Link to My Itineraries)
    private Long itineraryId;
    private String itineraryTitle;
    private String itineraryDestination;
    private String itineraryDuration;
    private Long itineraryBudget;
    private Integer itineraryPlacesCount;
    private Boolean itineraryIsAi;
    private String itineraryCoverImageUrl;

    // Attached Place (Check-in Location)
    private Long placeId;
    private String placeName;
    private String placeAddress;
    private String placeCity;
    private String placeCoverImageUrl;
    private Double placeAverageRating;
    private Integer placeReviewCount;
    private String placeCategoryName;
    private java.math.BigDecimal placeTicketPrice;
    private String placeOpenHours;

    // Shared / Repost Info
    private Long sharedPostId;
    private PostDto sharedPost;

    /** Persisted tag payload. */
    private List<Long> taggedUserIds;
    /** Resolved tag cards for clients: id, fullName, handle, avatar. */
    private List<java.util.Map<String, Object>> taggedUsers;

    public java.util.Map<String, Object> getAuthor() {
        java.util.Map<String, Object> authorMap = new java.util.HashMap<>();
        authorMap.put("id", authorId != null ? authorId : 1L);
        authorMap.put("fullName", authorName != null ? authorName : "Thành viên Wayfare");
        authorMap.put("name", authorName != null ? authorName : "Thành viên Wayfare");
        authorMap.put("email", authorEmail);
        authorMap.put("handle", authorHandle != null ? authorHandle : "@wayfarer");
        authorMap.put("avatar", authorAvatar != null ? authorAvatar : "https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=300&q=80");
        authorMap.put("role", authorRole != null ? authorRole : "Phượt thủ tự do");
        authorMap.put("tier", authorTier != null ? authorTier : "bronze");
        authorMap.put("authorTier", authorTier != null ? authorTier : "bronze");
        return authorMap;
    }
}

