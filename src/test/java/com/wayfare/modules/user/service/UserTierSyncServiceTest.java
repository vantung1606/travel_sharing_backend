package com.wayfare.modules.user.service;

import com.wayfare.entity.Role;
import com.wayfare.entity.User;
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

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserTierSyncServiceTest {

    @Mock UserRepository userRepository;
    @Mock ItineraryRepository itineraryRepository;
    @Mock PostRepository postRepository;
    @Mock UserFollowRepository userFollowRepository;

    @InjectMocks UserTierSyncService service;

    private User member;

    @BeforeEach
    void setUp() {
        member = User.builder()
                .id(7L)
                .email("member@example.invalid")
                .roles(Set.of(Role.builder().name("ROLE_USER").build()))
                .tier("gold")
                .build();
    }

    @Test
    void xpThresholdsMapToTiers() {
        assertEquals("bronze", UserTierSyncService.tierFromXp(0));
        assertEquals("bronze", UserTierSyncService.tierFromXp(149));
        assertEquals("silver", UserTierSyncService.tierFromXp(150));
        assertEquals("gold", UserTierSyncService.tierFromXp(400));
        assertEquals("diamond", UserTierSyncService.tierFromXp(800));
    }

    @Test
    void snapshotUsesQualifyingCountsNotStoredTier() {
        when(itineraryRepository.countQualifyingByCreatorId(7L)).thenReturn(1L);
        when(postRepository.countByAuthorIdAndStatus(7L, "ACTIVE")).thenReturn(1L);
        when(userFollowRepository.countByFollowingId(7L)).thenReturn(2L);

        var snap = service.snapshot(member);

        assertEquals(1L * 60 + 1L * 40 + 2L * 15, snap.xp());
        assertEquals("bronze", snap.tier());
        assertEquals(1L, snap.itinerariesCount());
        assertEquals(1L, snap.postsCount());
        assertEquals(2L, snap.followersCount());
    }

    @Test
    void adminAlwaysDiamondRegardlessOfXp() {
        User admin = User.builder()
                .id(8L)
                .email("admin@example.invalid")
                .roles(Set.of(Role.builder().name("ROLE_ADMIN").build()))
                .tier("bronze")
                .build();
        when(itineraryRepository.countQualifyingByCreatorId(8L)).thenReturn(0L);
        when(postRepository.countByAuthorIdAndStatus(8L, "ACTIVE")).thenReturn(0L);
        when(userFollowRepository.countByFollowingId(8L)).thenReturn(0L);

        assertEquals("diamond", service.snapshot(admin).tier());
        assertEquals(0L, service.snapshot(admin).xp());
    }
}
