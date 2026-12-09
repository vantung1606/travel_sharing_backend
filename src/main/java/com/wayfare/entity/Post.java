package com.wayfare.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "posts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Post {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "itinerary_id")
    private Itinerary itinerary;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "place_id")
    private Place place;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shared_post_id")
    private Post sharedPost;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    @Column(name = "location_tag", length = 150)
    private String locationTag;

    @Column(columnDefinition = "TEXT")
    private String images; // Stores image URLs separated by ';;;'

    @Column(name = "video_url", length = 500)
    private String videoUrl;

    @Builder.Default
    @Column(name = "visibility", length = 20, nullable = false)
    private String visibility = "PUBLIC"; // PUBLIC, FRIENDS, PRIVATE

    @Builder.Default
    @Column(name = "like_count")
    private Integer likeCount = 0;

    @Builder.Default
    @Column(name = "comment_count")
    private Integer commentCount = 0;

    @Builder.Default
    @Column(name = "comment_locked")
    private Boolean commentLocked = false;

    @Builder.Default
    @Column(name = "status", length = 30)
    private String status = "ACTIVE"; // ACTIVE, PENDING_REPORT, HIDDEN, REMOVED

    @Column(name = "category", length = 100)
    private String category; // e.g., "Nguy cơ an toàn & Pháp luật", "Spam Thương Mại"

    @Builder.Default
    @Column(name = "ai_safety_score")
    private Integer aiSafetyScore = 98; // 0 to 100

    @Column(name = "ai_flag_reason", columnDefinition = "TEXT")
    private String aiFlagReason;

    @Builder.Default
    @Column(name = "reports_count")
    private Integer reportsCount = 0;

    @Column(name = "report_reason", columnDefinition = "TEXT")
    private String reportReason;

    @Column(name = "badge_text", length = 100)
    private String badgeText;

    @Column(name = "flag_source", length = 20)
    private String flagSource; // "AI" (WanderAI quét bài) hoặc "USER" (Người dùng báo cáo)

    /** Comma-separated tagged user IDs (LG-08). */
    @Column(name = "tagged_user_ids", length = 1000)
    private String taggedUserIds;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public boolean isCommentLocked() {
        return Boolean.TRUE.equals(commentLocked);
    }

    public String getFirstImage() {
        if (images != null && !images.isBlank()) {
            String[] parts = images.split(";;;");
            if (parts.length > 0 && !parts[0].isBlank()) {
                return parts[0].trim();
            }
        }
        return null;
    }
}
