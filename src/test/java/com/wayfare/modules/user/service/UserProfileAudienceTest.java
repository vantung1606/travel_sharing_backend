package com.wayfare.modules.user.service;

import com.wayfare.entity.Itinerary;
import com.wayfare.entity.Post;
import com.wayfare.entity.User;
import com.wayfare.modules.community.dto.PostDto;
import com.wayfare.modules.community.service.PostService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.UserFollowRepository;
import com.wayfare.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserProfileAudienceTest {
    @Mock UserRepository userRepository;
    @Mock UserFollowRepository userFollowRepository;
    @Mock PostRepository postRepository;
    @Mock ItineraryRepository itineraryRepository;
    @Mock NotificationService notificationService;
    @Mock PostService postService;
    @Mock PasswordEncoder passwordEncoder;
    @Mock UserTierSyncService userTierSyncService;

    @InjectMocks UserFollowService userFollowService;

    @BeforeEach
    void stubTier() {
        when(userTierSyncService.snapshot(any(User.class)))
                .thenReturn(new UserTierSyncService.TierSnapshot("bronze", 0L, 0L, 0L, 0L));
    }

    private User user(long id, String email) {
        return User.builder()
                .id(id)
                .email(email)
                .fullName("User " + id)
                .roles(Set.of())
                .build();
    }

    private Post post(long id, User author, String visibility) {
        return Post.builder()
                .id(id)
                .author(author)
                .visibility(visibility)
                .status("ACTIVE")
                .title("Post " + id)
                .content("Content")
                .createdAt(LocalDateTime.now())
                .build();
    }

    @Test
    void publicProfileShowsOnlyPublicAndFollowedFriendsPostsAndPublicTrips() {
        User author = user(1, "author@example.invalid");
        User follower = user(2, "follower@example.invalid");
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(author));
        when(userRepository.findByEmail(follower.getEmail())).thenReturn(java.util.Optional.of(follower));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(true);
        when(userFollowRepository.countByFollowingId(1L)).thenReturn(3L);
        when(userFollowRepository.countByFollowerId(1L)).thenReturn(4L);
        when(postRepository.findByAuthorOrderByCreatedAtDesc(author)).thenReturn(List.of(
                post(10, author, "PUBLIC"),
                post(11, author, "FRIENDS"),
                post(12, author, "PRIVATE")
        ));
        when(postService.mapToDto(any(Post.class), any())).thenAnswer(invocation ->
                PostDto.builder().id(((Post) invocation.getArgument(0)).getId()).build());
        when(itineraryRepository.findByCreatorOrderByCreatedAtDesc(author)).thenReturn(List.of(
                Itinerary.builder().id(20L).creator(author).isPublic(true).status("ACTIVE").title("Public").build(),
                Itinerary.builder().id(21L).creator(author).isPublic(false).status("ACTIVE").title("Private").build()
        ));

        var profile = userFollowService.getUserProfile(1L, follower.getEmail());

        assertEquals(List.of(10L, 11L), profile.getPosts().stream().map(PostDto::getId).toList());
        assertEquals(2, profile.getPostsCount());
        assertEquals(List.of(20L), profile.getItineraries().stream().map(itinerary -> itinerary.getId()).toList());
        assertEquals(1, profile.getItinerariesCount());
    }

    @Test
    void publicProfileHidesFriendsPostsFromNonFollowers() {
        User author = user(1, "author@example.invalid");
        User viewer = user(2, "viewer@example.invalid");
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(author));
        when(userRepository.findByEmail(viewer.getEmail())).thenReturn(java.util.Optional.of(viewer));
        when(userFollowRepository.existsByFollowerIdAndFollowingId(2L, 1L)).thenReturn(false);
        when(userFollowRepository.countByFollowingId(1L)).thenReturn(0L);
        when(userFollowRepository.countByFollowerId(1L)).thenReturn(0L);
        when(postRepository.findByAuthorOrderByCreatedAtDesc(author)).thenReturn(List.of(
                post(10, author, "PUBLIC"), post(11, author, "FRIENDS")
        ));
        when(postService.mapToDto(any(Post.class), any())).thenAnswer(invocation ->
                PostDto.builder().id(((Post) invocation.getArgument(0)).getId()).build());
        when(itineraryRepository.findByCreatorOrderByCreatedAtDesc(author)).thenReturn(List.of());

        var profile = userFollowService.getUserProfile(1L, viewer.getEmail());

        assertEquals(List.of(10L), profile.getPosts().stream().map(PostDto::getId).toList());
        assertEquals(1, profile.getPostsCount());
    }
}
