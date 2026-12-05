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

    private final UserRepository userRepository;
    private final ItineraryRepository itineraryRepository;
    private final PostRepository postRepository;
    private final UserFollowRepository userFollowRepository;

    public String computeEffectiveTier(User user) {
        if (user == null) return "bronze";
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName() != null && r.getName().contains("ADMIN"));
        if (isAdmin) return "diamond";

        String dbRaw = user.getTier() != null ? user.getTier().trim().toLowerCase() : "bronze";
        int dbLevel = "diamond".equals(dbRaw) ? 4 : ("gold".equals(dbRaw) ? 3 : ("silver".equals(dbRaw) ? 2 : 1));

        long itinsCount = user.getId() != null ? itineraryRepository.countByCreatorId(user.getId()) : 0L;
        long postsCount = user.getId() != null ? postRepository.countByAuthorId(user.getId()) : 0L;
        long followersCount = user.getId() != null ? userFollowRepository.countByFollowingId(user.getId()) : 0L;
        long xp = (itinsCount * 60L) + (postsCount * 40L) + (followersCount * 15L);

        int xpLevel = xp >= 800 ? 4 : (xp >= 400 ? 3 : (xp >= 150 ? 2 : 1));
        int finalLevel = Math.max(dbLevel, xpLevel);
        return finalLevel == 4 ? "diamond" : (finalLevel == 3 ? "gold" : (finalLevel == 2 ? "silver" : "bronze"));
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

