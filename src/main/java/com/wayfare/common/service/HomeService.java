package com.wayfare.common.service;

import com.wayfare.modules.community.dto.PostDto;
import com.wayfare.modules.community.service.PostService;
import com.wayfare.common.dto.HomeStatsDto;

import com.wayfare.entity.Itinerary;
import com.wayfare.entity.Post;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.DecimalFormat;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class HomeService {

    private final ItineraryRepository itineraryRepository;
    private final PlaceRepository placeRepository;
    private final PostRepository postRepository;
    private final UserRepository userRepository;
    private final PostService postService;

    @Transactional(readOnly = true)
    public HomeStatsDto getHomeStats() {
        log.info("Computing public home statistics");
        long itinCount = itineraryRepository.countPublic();
        long placeCount = placeRepository.count();
        long postCount = postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE");
        long userCount = userRepository.count();
        Long totalLikes = postRepository.sumPublicActiveLikes();
        Long totalComments = postRepository.sumPublicActiveComments();

        return HomeStatsDto.builder()
                .totalItineraries(itinCount)
                .totalPlaces(placeCount)
                .totalPosts(postCount)
                .totalUsers(userCount)
                .totalLikes(totalLikes != null ? totalLikes : 0L)
                .totalComments(totalComments != null ? totalComments : 0L)
                .build();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getFeaturedItineraries(String region) {
        log.info("Fetching featured itineraries for region: {}", region);
        List<Itinerary> list = itineraryRepository.findPublicWithCreator();

        List<Map<String, Object>> result = new ArrayList<>();
        DecimalFormat df = new DecimalFormat("#,###");

        for (Itinerary itin : list) {
            String tourRegion = determineRegion(itin.getDestination());
            if (region != null && !"all".equalsIgnoreCase(region) && !tourRegion.equalsIgnoreCase(region)) {
                continue;
            }

            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", itin.getId());
            map.put("title", itin.getTitle());
            map.put("destination", itin.getDestination());
            map.put("location", itin.getDestination());
            map.put("region", tourRegion);
            if (itin.getCoverImageUrl() != null) {
                map.put("image", itin.getCoverImageUrl());
            }
            if (itin.getStartDate() != null && itin.getEndDate() != null) {
                long days = ChronoUnit.DAYS.between(itin.getStartDate(), itin.getEndDate()) + 1;
                map.put("duration", days + " Ngày " + Math.max(0, days - 1) + " Đêm");
            }
            if (Boolean.TRUE.equals(itin.getIsAiGenerated())) {
                map.put("tag", "AI");
            }
            if (itin.getTravelStyle() != null) {
                map.put("category", itin.getTravelStyle());
            }
            if (itin.getBudgetTotal() != null) {
                map.put("price", df.format(itin.getBudgetTotal()) + "đ");
            }
            result.add(map);
        }

        return result;
    }

    @Transactional(readOnly = true)
    public List<PostDto> getCommunityHighlights() {
        log.info("Fetching community highlights for homepage");
        try {
            List<Post> posts = postRepository.findPublicActiveHighlights(PageRequest.of(0, 4));
            return posts.stream()
                    .map(p -> postService.mapToDto(p, null))
                    .collect(Collectors.toList());
        } catch (Exception e) {
            log.warn("Error fetching community highlights: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public List<String> getTrendingDestinations() {
        return List.of(
                "Đà Lạt",
                "Phú Quốc",
                "Sa Pa",
                "Đà Nẵng & Hội An",
                "Mù Cang Chải",
                "Ninh Bình",
                "Hà Giang"
        );
    }

    private String determineRegion(String dest) {
        if (dest == null) return "bac";
        String lower = dest.toLowerCase();
        if (lower.contains("đà nẵng") || lower.contains("hội an") || lower.contains("huế") || lower.contains("quy nhơn") || lower.contains("nha trang")) {
            return "trung";
        }
        if (lower.contains("phú quốc") || lower.contains("sài gòn") || lower.contains("hồ chí minh") || lower.contains("vũng tàu") || lower.contains("cần thơ")) {
            return "nam";
        }
        return "bac";
    }
}
