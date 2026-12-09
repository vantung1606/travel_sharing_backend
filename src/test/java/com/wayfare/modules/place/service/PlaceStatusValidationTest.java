package com.wayfare.modules.place.service;

import com.wayfare.entity.Place;
import com.wayfare.repository.*;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlaceStatusValidationTest {
    @Mock PlaceRepository places;
    @Mock PlaceImageRepository images;
    @Mock UserRepository users;
    @Mock ActivityLogService activity;
    @Mock AiPlaceModerationService moderation;
    @Mock NotificationService notifications;
    @Mock GeocodingService geocoding;
    @InjectMocks PlaceService service;

    @Test void arbitraryStatusIsRejectedWithoutSaving() {
        lenient().when(places.findById(1L)).thenReturn(Optional.of(Place.builder().id(1L).status("ACTIVE").build()));
        assertThrows(IllegalArgumentException.class, () -> service.updatePlaceStatus(1L, "made_up"));
        verify(places, never()).save(any());
    }

    @Test void nullStatusIsRejectedWithoutSaving() {
        lenient().when(places.findById(1L)).thenReturn(Optional.of(Place.builder().id(1L).status("ACTIVE").build()));
        assertThrows(IllegalArgumentException.class, () -> service.updatePlaceStatus(1L, null));
        verify(places, never()).save(any());
    }
}
