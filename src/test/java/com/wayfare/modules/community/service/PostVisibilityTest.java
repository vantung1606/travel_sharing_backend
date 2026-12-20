package com.wayfare.modules.community.service;

import com.wayfare.entity.Post;
import com.wayfare.entity.User;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.modules.community.dto.CreatePostRequest;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PostVisibilityTest {
    @Mock PostRepository postRepository;
    @Mock PostLikeRepository postLikeRepository;
    @Mock PostCommentRepository postCommentRepository;
    @Mock UserRepository userRepository;
    @Mock ItineraryRepository itineraryRepository;
    @Mock ItineraryDetailRepository itineraryDetailRepository;
    @Mock PlaceRepository placeRepository;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;
    @Mock AiContentModerationService aiContentModerationService;
    @Mock ReportRepository reportRepository;
    @Mock PostBookmarkRepository postBookmarkRepository;
    @Mock UserFollowRepository userFollowRepository;
    @Mock com.wayfare.modules.user.service.UserTierSyncService userTierSyncService;

    @InjectMocks PostService postService;

    private User user(long id) {
        return User.builder()
                .id(id)
                .email("user" + id + "@example.invalid")
                .fullName("User " + id)
                .roles(Set.of())
                .build();
    }

    private Post post(long id, User author, String visibility) {
        return Post.builder()
                .id(id)
                .author(author)
                .title("Post " + id)
                .content("Content " + id)
                .visibility(visibility)
                .status("ACTIVE")
                .createdAt(LocalDateTime.now())
                .build();
    }

    @Test
    void anonymousFeedContainsOnlyPublicPosts() {
        User author = user(1);
        when(postRepository.findVisibleCommunityFeed(isNull(), isNull(), isNull(), isNull(), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(post(1, author, "PUBLIC"))));

        var result = postService.getCommunityPosts(null, null, null);

        assertEquals(List.of(1L), result.stream().map(dto -> dto.getId()).toList());
    }

    @Test
    void followerCanSeeFriendsPostsButNotPrivatePosts() {
        User author = user(1);
        User follower = user(2);
        when(userRepository.findByEmail(follower.getEmail())).thenReturn(Optional.of(follower));
        when(postRepository.findVisibleCommunityFeed(eq(2L), isNull(), isNull(), isNull(), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(
                        post(1, author, "PUBLIC"),
                        post(2, author, "FRIENDS")
                )));

        var result = postService.getCommunityPosts(null, null, follower.getEmail());

        assertEquals(List.of(1L, 2L), result.stream().map(dto -> dto.getId()).toList());
    }

    @Test
    void oneWayFollowCannotSeeFriendsPosts() {
        User author = user(1);
        User viewer = user(2);
        Post friendsPost = post(9, author, "FRIENDS");
        when(postRepository.findById(9L)).thenReturn(Optional.of(friendsPost));
        when(userRepository.findByEmail(viewer.getEmail())).thenReturn(Optional.of(viewer));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(true);
        when(userFollowRepository.existsByFollowerIdAndFollowingId(1L, 2L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class,
                () -> postService.getPostById(9L, viewer.getEmail()));
    }

    @Test
    void nonFollowerCannotReadFriendsPostCommentsById() {
        User author = user(1);
        User viewer = user(2);
        Post friendsPost = post(9, author, "FRIENDS");
        when(postRepository.findById(9L)).thenReturn(Optional.of(friendsPost));
        when(userRepository.findByEmail(viewer.getEmail())).thenReturn(Optional.of(viewer));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class,
                () -> postService.getPostComments(9L, viewer.getEmail()));
        verify(postCommentRepository, never()).findByPostIdOrderByCreatedAtAsc(anyLong());
    }

    @Test
    void followerCanReadFriendsPostComments() {
        User author = user(1);
        User follower = user(2);
        Post friendsPost = post(9, author, "FRIENDS");
        when(postRepository.findById(9L)).thenReturn(Optional.of(friendsPost));
        when(userRepository.findByEmail(follower.getEmail())).thenReturn(Optional.of(follower));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(true);
        when(userFollowRepository.existsByFollowerIdAndFollowingId(1L, 2L)).thenReturn(true);
        when(postCommentRepository.findByPostIdOrderByCreatedAtAsc(9L)).thenReturn(List.of());

        assertTrue(postService.getPostComments(9L, follower.getEmail()).isEmpty());
        verify(postCommentRepository).findByPostIdOrderByCreatedAtAsc(9L);
    }

    @Test
    void unrelatedViewerCannotReadPrivatePostById() {
        User author = user(1);
        User viewer = user(2);
        when(postRepository.findById(9L)).thenReturn(Optional.of(post(9, author, "PRIVATE")));
        when(userRepository.findByEmail(viewer.getEmail())).thenReturn(Optional.of(viewer));

        assertThrows(ResourceNotFoundException.class,
                () -> postService.getPostById(9L, viewer.getEmail()));
    }

    @Test
    void cannotReshareFriendsPostToPublicAudience() {
        User author = user(1);
        User sharer = user(2);
        when(userRepository.findByEmail(sharer.getEmail())).thenReturn(Optional.of(sharer));
        when(postRepository.findById(9L)).thenReturn(Optional.of(post(9, author, "FRIENDS")));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(true);
        when(userFollowRepository.existsByFollowerIdAndFollowingId(1L, 2L)).thenReturn(true);
        CreatePostRequest request = CreatePostRequest.builder()
                .title("Reshare")
                .content("Caption")
                .sharedPostId(9L)
                .visibility("PUBLIC")
                .build();

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> postService.createPost(request, sharer.getEmail(), null));
        verify(postRepository, never()).save(any(Post.class));
    }

    @Test
    void publicRepostDoesNotExposePreviouslySharedPrivatePost() {
        User author = user(1);
        Post privateOriginal = post(9, author, "PRIVATE");
        Post publicRepost = post(10, user(2), "PUBLIC");
        publicRepost.setSharedPost(privateOriginal);

        var dto = postService.mapToDto(publicRepost, null);

        assertNull(dto.getSharedPost());
        assertEquals(9L, dto.getSharedPostId());
    }

    @Test
    void nonFollowerCannotLikeFriendsPostById() {
        User author = user(1);
        User viewer = user(2);
        Post friendsPost = post(9, author, "FRIENDS");
        when(postRepository.findById(9L)).thenReturn(Optional.of(friendsPost));
        when(userRepository.findByEmail(viewer.getEmail())).thenReturn(Optional.of(viewer));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class,
                () -> postService.toggleLikePost(9L, viewer.getEmail()));
        verify(postLikeRepository, never()).findByUserIdAndPostId(eq(2L), eq(9L));
    }
}
