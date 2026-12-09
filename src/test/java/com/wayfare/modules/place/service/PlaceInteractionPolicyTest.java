package com.wayfare.modules.place.service;

import com.wayfare.entity.Place;
import com.wayfare.entity.User;
import com.wayfare.modules.place.dto.CreateReviewRequest;
import com.wayfare.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlaceInteractionPolicyTest {
    @Mock PlaceRepository places;
    @Mock UserRepository users;
    @Mock ReviewRepository reviews;
    @Mock SavedPlaceRepository saved;
    @Mock PlaceService placeMapper;
    @InjectMocks ReviewService reviewService;
    @InjectMocks SavedPlaceService savedService;

    @Test void pendingPlaceCannotBeReviewed() {
        when(places.findById(1L)).thenReturn(Optional.of(Place.builder().id(1L).status("PENDING_APPROVAL").build()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> reviewService.addReview(1L, new CreateReviewRequest(), "user@example.invalid"));
        verifyNoInteractions(reviews);
    }

    @Test void hiddenPlaceReviewsAreNotPublic() {
        when(places.findById(1L)).thenReturn(Optional.of(Place.builder().id(1L).status("HIDDEN").build()));
        assertThrows(com.wayfare.exception.ResourceNotFoundException.class,
                () -> reviewService.getReviewsByPlaceId(1L));
        verifyNoInteractions(reviews);
    }

    @Test void activePlaceCanBeSaved() {
        when(users.findByEmail("user@example.invalid")).thenReturn(Optional.of(User.builder().id(2L).build()));
        when(places.findById(1L)).thenReturn(Optional.of(Place.builder().id(1L).status("ACTIVE").build()));
        savedService.addSavedPlace("user@example.invalid", 1L);
        verify(saved).save(argThat(value -> value.getPlace().getId().equals(1L)
                && value.getUser().getId().equals(2L)));
    }

    @Test void rejectedPlaceCannotBeSaved() {
        when(users.findByEmail("user@example.invalid")).thenReturn(Optional.of(User.builder().id(2L).build()));
        when(places.findById(1L)).thenReturn(Optional.of(Place.builder().id(1L).status("REJECTED").build()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> savedService.addSavedPlace("user@example.invalid", 1L));
        verifyNoInteractions(saved);
    }
}
