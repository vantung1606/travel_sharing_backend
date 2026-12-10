package com.wayfare.modules.user.service;

import com.wayfare.entity.User;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.UserFollowRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserTierSyncService {

    public static final int XP_PER_ITINERARY = 60;
    public static final int XP_PER_POST = 40;
    public static final int XP_PER_FOLLOWER = 15;

    private final UserRepository userRepository;
    private final ItineraryRepository itineraryRepository;
    private final PostRepository postRepository;
    private final UserFollowRepository userFollowRepository;

    public record TierSnapshot(
            String tier,
            long xp,
            long itinerariesCount,
            long postsCount,
            long followersCount
    ) {}

    public static String tierFromXp(long xp) {
        if (xp >= 800) return "diamond";
        if (xp >= 400) return "gold";
        if (xp >= 150) return "silver";
        return "bronze";
    }

    public static long xpFromCounts(long itinerariesCount, long postsCount, long followersCount) {
        return (itinerariesCount * XP_PER_ITINERARY) + (postsCount * XP_PER_POST) + (followersCount * XP_PER_FOLLOWER);
    }

    public boolean isAdmin(User user) {
        return user != null && user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName() != null && r.getName().contains("ADMIN"));
    }

    public TierSnapshot snapshot(User user) {
        if (user == null) {
            return new TierSnapshot("bronze", 0L, 0L, 0L, 0L);
        }
        long itinerariesCount = user.getId() != null
                ? itineraryRepository.countQualifyingByCreatorId(user.getId()) : 0L;
        long postsCount = user.getId() != null
                ? postRepository.countByAuthorIdAndStatus(user.getId(), "ACTIVE") : 0L;
        long followersCount = user.getId() != null
                ? userFollowRepository.countByFollowingId(user.getId()) : 0L;
        long xp = xpFromCounts(itinerariesCount, postsCount, followersCount);
        String tier = isAdmin(user) ? "diamond" : tierFromXp(xp);
        return new TierSnapshot(tier, xp, itinerariesCount, postsCount, followersCount);
    }

    public String computeEffectiveTier(User user) {
        return snapshot(user).tier();
    }

    @Transactional
    public void syncUserTier(User user) {
        if (user == null || user.getId() == null) return;
        try {
            String effectiveTier = computeEffectiveTier(user);
            String currentTier = user.getTier() != null ? user.getTier().trim().toLowerCase() : "bronze";
            if (!effectiveTier.equalsIgnoreCase(currentTier)) {
                user.setTier(effectiveTier);
                userRepository.save(user);
                log.info("Synced DB tier for user {} ({}) from '{}' to '{}'",
                        user.getId(), user.getEmail(), currentTier, effectiveTier);
            }
        } catch (Exception e) {
            log.warn("Failed to sync tier for user {}: {}", user.getId(), e.getMessage());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void backfillAllUserTiersOnStartup() {
        try {
            List<User> users = userRepository.findAll();
            int updatedCount = 0;
            for (User u : users) {
                String effectiveTier = computeEffectiveTier(u);
                String currentTier = u.getTier() != null ? u.getTier().trim().toLowerCase() : "bronze";
                if (!effectiveTier.equalsIgnoreCase(currentTier)) {
                    u.setTier(effectiveTier);
                    userRepository.save(u);
                    updatedCount++;
                }
            }
            if (updatedCount > 0) {
                log.info("Backfilled DB tier for {} existing users on startup", updatedCount);
            }
        } catch (Exception e) {
            log.warn("Startup tier backfill skipped/failed: {}", e.getMessage());
        }
    }
}
