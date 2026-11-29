package com.wayfare.modules.itinerary.service;

import com.wayfare.entity.Itinerary;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrivateItineraryAccessTest {
    @Mock ItineraryRepository itineraryRepository;
    @Mock ItineraryDetailRepository itineraryDetailRepository;
    @Mock ItineraryMemberRepository itineraryMemberRepository;
    @Mock ItineraryExpenseRepository itineraryExpenseRepository;
    @Mock UserRepository userRepository;
    @Mock PlaceRepository placeRepository;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;
    @Mock PostRepository postRepository;

    @InjectMocks ItineraryService itineraryService;

    private Itinerary privateItinerary() {
        return Itinerary.builder()
                .id(15L)
                .title("Private trip")
                .destination("Da Nang")
                .isPublic(false)
                .build();
    }

    @Test
    void anonymousViewerCannotReadPrivateItineraryDetails() {
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(privateItinerary()));

        assertThrows(ResourceNotFoundException.class,
                () -> itineraryService.getItineraryById(15L, null));
        verify(itineraryDetailRepository, never()).findByItineraryOrderByDayNumberAscVisitOrderAsc(
                org.mockito.ArgumentMatchers.any(Itinerary.class));
    }

    @Test
    void anonymousViewerCannotReadPrivateBudgetSummary() {
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(privateItinerary()));

        assertThrows(ResourceNotFoundException.class,
                () -> itineraryService.getBudgetSummary(15L, null));
        verify(itineraryExpenseRepository, never()).getTotalExpensesByItineraryId(15L);
    }
}
