package com.wayfare.common.service;

import com.wayfare.entity.Itinerary;
import com.wayfare.entity.Post;
import com.wayfare.entity.User;
import com.wayfare.modules.community.dto.PostDto;
import com.wayfare.modules.community.service.PostService;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HomeServiceTest {

    @Mock ItineraryRepository itineraryRepository;
    @Mock PlaceRepository placeRepository;
    @Mock PostRepository postRepository;
    @Mock UserRepository userRepository;
    @Mock PostService postService;
    @InjectMocks HomeService homeService;

    @Test
    void homeStatsUsePublicActiveInventoryWithoutMarketingFloors() {
        when(itineraryRepository.countPublic()).thenReturn(2L);
        when(placeRepository.count()).thenReturn(3L);
        when(postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE")).thenReturn(4L);
        when(userRepository.count()).thenReturn(5L);
        when(postRepository.sumPublicActiveLikes()).thenReturn(null);
        when(postRepository.sumPublicActiveComments()).thenReturn(7L);

        var stats = homeService.getHomeStats();

        assertEquals(2L, stats.getTotalItineraries());
        assertEquals(3L, stats.getTotalPlaces());
        assertEquals(4L, stats.getTotalPosts());
        assertEquals(5L, stats.getTotalUsers());
        assertEquals(0L, stats.getTotalLikes());
        assertEquals(7L, stats.getTotalComments());
        verify(postRepository, never()).count();
        verify(itineraryRepository, never()).count();
        verify(postRepository, never()).sumAllLikes();
        verify(postRepository, never()).sumAllComments();
    }

    @Test
    void featuredItinerariesUsePublicQueryAndRealDurationWithoutCuratedFallback() {
        Itinerary trip = Itinerary.builder()
                .id(9L)
                .title("Hà Giang 7 ngày")
                .destination("Hà Giang")
                .isPublic(true)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 1, 7))
                .budgetTotal(new BigDecimal("1000000"))
                .build();
        when(itineraryRepository.findPublicWithCreator()).thenReturn(List.of(trip));

        var result = homeService.getFeaturedItineraries("all");

        assertEquals(1, result.size());
        assertEquals("Hà Giang 7 ngày", result.get(0).get("title"));
        assertEquals("7 Ngày 6 Đêm", result.get(0).get("duration"));
        assertFalse(result.get(0).containsKey("rating"));
        assertFalse(result.get(0).containsKey("saves"));
        verify(itineraryRepository, never()).findAllWithCreator();
    }

    @Test
    void communityHighlightsArePublicActiveOnlyAndSkipFindAllFallback() {
        User author = User.builder().id(1L).email("a@example.invalid").fullName("A").build();
        Post publicPost = Post.builder().id(1L).author(author).title("P").content("C")
                .visibility("PUBLIC").status("ACTIVE").likeCount(2).build();
        when(postRepository.findPublicActiveHighlights(any(Pageable.class))).thenReturn(List.of(publicPost));
        when(postService.mapToDto(publicPost, null)).thenReturn(PostDto.builder().id(1L).visibility("PUBLIC").status("ACTIVE").build());

        var result = homeService.getCommunityHighlights();

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).getId());
        verify(postRepository, never()).findAll();
        verify(postRepository, never()).findByStatusOrderByCreatedAtDesc("ACTIVE");
    }
}
