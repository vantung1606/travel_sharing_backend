package com.wayfare.modules.itinerary.service;

import com.wayfare.common.dto.PagedResponse;
import com.wayfare.entity.Itinerary;
import com.wayfare.entity.ItineraryDetail;
import com.wayfare.entity.ItineraryExpense;
import com.wayfare.entity.ItineraryMember;
import com.wayfare.entity.Role;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.itinerary.dto.ItineraryDetailDto;
import com.wayfare.modules.itinerary.dto.ItineraryDto;
import com.wayfare.modules.itinerary.dto.ItineraryExpenseDto;
import com.wayfare.modules.itinerary.dto.ReorderItineraryDetailRequest;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.modules.user.service.UserTierSyncService;
import com.wayfare.repository.ItineraryDetailRepository;
import com.wayfare.repository.ItineraryExpenseRepository;
import com.wayfare.repository.ItineraryMemberRepository;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ItineraryAuditFixTest {
    @Mock ItineraryRepository itineraryRepository;
    @Mock ItineraryDetailRepository itineraryDetailRepository;
    @Mock ItineraryMemberRepository itineraryMemberRepository;
    @Mock ItineraryExpenseRepository itineraryExpenseRepository;
    @Mock UserRepository userRepository;
    @Mock PlaceRepository placeRepository;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;
    @Mock PostRepository postRepository;
    @Mock UserTierSyncService userTierSyncService;

    @InjectMocks ItineraryService itineraryService;

    private final AtomicLong ids = new AtomicLong(100);

    private User user(long id, String email) {
        return User.builder().id(id).email(email).fullName("User " + id).roles(Set.of()).build();
    }

    private Itinerary publicTrip(User creator) {
        return Itinerary.builder()
                .id(15L)
                .creator(creator)
                .title("Hanh trinh 9 ngay Sai Gon")
                .destination("Da Nang")
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 1, 3))
                .budgetTotal(new BigDecimal("3000000.00"))
                .isPublic(true)
                .status("ACTIVE")
                .groupType("Ban be")
                .travelStyle("Am thuc")
                .build();
    }

    @BeforeEach
    void stubSaves() {
        lenient().when(itineraryRepository.save(any(Itinerary.class))).thenAnswer(inv -> {
            Itinerary i = inv.getArgument(0);
            if (i.getId() == null) i.setId(ids.incrementAndGet());
            return i;
        });
        lenient().when(itineraryMemberRepository.save(any(ItineraryMember.class))).thenAnswer(inv -> {
            ItineraryMember m = inv.getArgument(0);
            if (m.getId() == null) m.setId(ids.incrementAndGet());
            return m;
        });
        lenient().when(itineraryDetailRepository.save(any(ItineraryDetail.class))).thenAnswer(inv -> {
            ItineraryDetail d = inv.getArgument(0);
            if (d.getId() == null) d.setId(ids.incrementAndGet());
            return d;
        });
        lenient().when(itineraryExpenseRepository.save(any(ItineraryExpense.class))).thenAnswer(inv -> {
            ItineraryExpense e = inv.getArgument(0);
            if (e.getId() == null) e.setId(ids.incrementAndGet());
            return e;
        });
        lenient().when(itineraryMemberRepository.findByItinerary(any())).thenReturn(List.of());
    }

    @Test
    void s05_publicOutsiderDetailRedactsEmailsExpensesAndBudget() {
        User owner = user(1, "owner@example.invalid");
        User outsider = user(2, "out@example.invalid");
        Itinerary trip = publicTrip(owner);
        ItineraryMember member = ItineraryMember.builder()
                .id(1L).itinerary(trip).user(owner).role("OWNER").build();

        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("out@example.invalid")).thenReturn(Optional.of(outsider));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 2L)).thenReturn(false);
        when(itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(trip)).thenReturn(List.of());
        when(itineraryMemberRepository.findByItinerary(trip)).thenReturn(List.of(member));

        ItineraryDto dto = itineraryService.getItineraryById(15L, "out@example.invalid");

        assertNull(dto.getCreatorEmail());
        assertTrue(dto.getMembers() == null || dto.getMembers().stream().allMatch(m -> m.getEmail() == null || m.getEmail().isBlank()));
        assertTrue(dto.getExpenses() == null || dto.getExpenses().isEmpty());
        assertNull(dto.getBudgetSummary());
        assertEquals(new BigDecimal("3000000.00"), dto.getBudgetTotal());
        assertEquals(1, dto.getParticipantCount());
        verify(itineraryExpenseRepository, never()).findByItineraryOrderByCreatedAtDesc(any());
    }

    @Test
    void s05_ownerStillSeesInternalExpenseAndEmail() {
        User owner = user(1, "owner@example.invalid");
        Itinerary trip = publicTrip(owner);
        ItineraryMember member = ItineraryMember.builder()
                .id(1L).itinerary(trip).user(owner).role("OWNER").build();
        ItineraryExpense expense = ItineraryExpense.builder()
                .id(9L).itinerary(trip).payer(owner).amount(new BigDecimal("10.00"))
                .receiptImageUrl("https://cdn.example/receipt.jpg").build();

        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 1L)).thenReturn(true);
        when(itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(trip)).thenReturn(List.of());
        when(itineraryMemberRepository.findByItinerary(trip)).thenReturn(List.of(member));
        when(itineraryExpenseRepository.findByItineraryOrderByCreatedAtDesc(trip)).thenReturn(List.of(expense));
        when(itineraryExpenseRepository.getTotalExpensesByItineraryId(15L)).thenReturn(new BigDecimal("10.00"));
        when(itineraryExpenseRepository.getExpensesByCategory(15L)).thenReturn(List.of());

        ItineraryDto dto = itineraryService.getItineraryById(15L, "owner@example.invalid");

        assertEquals("owner@example.invalid", dto.getCreatorEmail());
        assertEquals("owner@example.invalid", dto.getMembers().get(0).getEmail());
        assertEquals(1, dto.getExpenses().size());
        assertNotNull(dto.getBudgetSummary());
        assertEquals("https://cdn.example/receipt.jpg", dto.getExpenses().get(0).getReceiptImageUrl());
    }

    @Test
    void lg02_durationUsesInclusiveDatesNotTitleRegex() {
        User owner = user(1, "owner@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findPublicWithCreator()).thenReturn(List.of(trip));
        when(itineraryMemberRepository.findByItinerary(trip)).thenReturn(List.of(
                ItineraryMember.builder().id(1L).itinerary(trip).user(owner).role("OWNER").build()));

        ItineraryDto dto = itineraryService.getAllItineraries(true, null).get(0);
        assertEquals(3, dto.getDurationDays());
    }

    @Test
    void lg01_clonePreservesDurationAndOwnerMembership() {
        User owner = user(1, "owner@example.invalid");
        User cloner = user(2, "cloner@example.invalid");
        Itinerary source = publicTrip(owner);
        source.setStartDate(LocalDate.of(2026, 2, 1));
        source.setEndDate(LocalDate.of(2026, 2, 7));

        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(source));
        when(userRepository.findByEmail("cloner@example.invalid")).thenReturn(Optional.of(cloner));
        when(itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(source)).thenReturn(List.of());
        lenient().when(itineraryMemberRepository.findByItinerary(any())).thenReturn(List.of());

        ItineraryDto cloned = itineraryService.cloneItinerary(15L, "cloner@example.invalid");

        long nights = ChronoUnit.DAYS.between(source.getStartDate(), source.getEndDate());
        assertEquals(nights, ChronoUnit.DAYS.between(cloned.getStartDate(), cloned.getEndDate()));
        assertEquals(7, cloned.getDurationDays());

        ArgumentCaptor<ItineraryMember> memberCap = ArgumentCaptor.forClass(ItineraryMember.class);
        verify(itineraryMemberRepository).save(memberCap.capture());
        assertEquals("OWNER", memberCap.getValue().getRole());
        assertEquals(2L, memberCap.getValue().getUser().getId());
        assertEquals(source.getGroupType(), cloned.getGroupType());
        assertEquals(source.getTravelStyle(), cloned.getTravelStyle());
        assertFalse(Boolean.TRUE.equals(cloned.getIsPublic()));
    }

    @Test
    void cloneOwnItineraryCreatesPrivateCopy() {
        User owner = user(1, "owner@example.invalid");
        Itinerary source = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(source));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));
        when(itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(source)).thenReturn(List.of());

        ItineraryDto cloned = itineraryService.cloneItinerary(15L, "owner@example.invalid");

        assertNotNull(cloned.getId());
        assertTrue(cloned.getTitle().startsWith("[Sao chép]"));
        assertFalse(Boolean.TRUE.equals(cloned.getIsPublic()));
        assertEquals(owner.getId(), cloned.getCreatorId());
    }

    @Test
    void lg01_cloneWithoutDatesUsesMaxDetailDay() {
        User owner = user(1, "owner@example.invalid");
        User cloner = user(2, "cloner@example.invalid");
        Itinerary source = publicTrip(owner);
        source.setStartDate(null);
        source.setEndDate(null);
        ItineraryDetail day3 = ItineraryDetail.builder()
                .id(40L).itinerary(source).dayNumber(3).visitOrder(1).locationName("Day 3").build();
        when(itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(source))
                .thenReturn(List.of(day3));

        ItineraryDto cloned = itineraryService.cloneItineraryContent(source, cloner);
        assertEquals(3, cloned.getDurationDays());
        assertEquals(2, ChronoUnit.DAYS.between(cloned.getStartDate(), cloned.getEndDate()));
        assertFalse(Boolean.TRUE.equals(cloned.getIsPublic()));
    }

    @Test
    void lg05_rejectsOutsiderAdminAsPayer() {
        User owner = user(1, "owner@example.invalid");
        User admin = User.builder()
                .id(9L)
                .email("admin@example.invalid")
                .fullName("Admin")
                .roles(Set.of(Role.builder().name("ROLE_ADMIN").build()))
                .build();
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 1L)).thenReturn(true);
        when(userRepository.findById(9L)).thenReturn(Optional.of(admin));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 9L)).thenReturn(false);

        assertThrows(IllegalArgumentException.class, () -> itineraryService.addExpense(15L,
                ItineraryExpenseDto.builder().payerId(9L).amount(new BigDecimal("50.00")).build(),
                "owner@example.invalid"));
        verify(itineraryExpenseRepository, never()).save(any());
    }

    @Test
    void lg04_cannotInviteFakeOwnerRole() {
        User owner = user(1, "owner@example.invalid");
        User invitee = user(3, "ed@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));
        when(userRepository.findByEmail("ed@example.invalid")).thenReturn(Optional.of(invitee));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 3L)).thenReturn(false);

        assertThrows(IllegalArgumentException.class,
                () -> itineraryService.addMember(15L, "ed@example.invalid", "OWNER", "owner@example.invalid"));
        verify(itineraryMemberRepository, never()).save(any());
    }

    @Test
    void lg04_cannotRemoveOwnerMembership() {
        User owner = user(1, "owner@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));

        assertThrows(IllegalArgumentException.class,
                () -> itineraryService.removeMember(15L, 1L, "owner@example.invalid"));
        verify(itineraryMemberRepository, never()).deleteByItineraryIdAndUserId(anyLong(), anyLong());
    }

    @Test
    void lg03_editorCanAddDetailButViewerCannot() {
        User owner = user(1, "owner@example.invalid");
        User editor = user(2, "ed@example.invalid");
        User viewer = user(3, "vw@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("ed@example.invalid")).thenReturn(Optional.of(editor));
        when(userRepository.findByEmail("vw@example.invalid")).thenReturn(Optional.of(viewer));
        when(itineraryMemberRepository.findByItineraryIdAndUserId(15L, 2L))
                .thenReturn(Optional.of(ItineraryMember.builder().role("EDITOR").user(editor).itinerary(trip).build()));
        when(itineraryMemberRepository.findByItineraryIdAndUserId(15L, 3L))
                .thenReturn(Optional.of(ItineraryMember.builder().role("VIEWER").user(viewer).itinerary(trip).build()));
        when(itineraryDetailRepository.findByItineraryIdOrderByDayNumberAscVisitOrderAsc(15L)).thenReturn(List.of());

        ItineraryDetailDto created = itineraryService.addDetail(15L, ItineraryDetailDto.builder()
                .locationName("Cau Rong").dayNumber(1).build(), "ed@example.invalid");
        assertEquals("Cau Rong", created.getLocationName());

        assertThrows(AccessDeniedException.class, () -> itineraryService.addDetail(15L,
                ItineraryDetailDto.builder().locationName("Hidden").dayNumber(1).build(), "vw@example.invalid"));
    }

    @Test
    void lg03_editorCannotDeleteTripOrChangePrivacy() {
        User owner = user(1, "owner@example.invalid");
        User editor = user(2, "ed@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("ed@example.invalid")).thenReturn(Optional.of(editor));

        assertThrows(AccessDeniedException.class, () -> itineraryService.deleteItinerary(15L, "ed@example.invalid"));
        assertThrows(AccessDeniedException.class, () -> itineraryService.toggleVisibility(15L, false, "ed@example.invalid"));
        verify(itineraryRepository, never()).delete(any());
    }

    @Test
    void lg05_rejectsNonMemberPayerAndDoesNotFallback() {
        User owner = user(1, "owner@example.invalid");
        User outsider = user(9, "x@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 1L)).thenReturn(true);
        when(userRepository.findById(9L)).thenReturn(Optional.of(outsider));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 9L)).thenReturn(false);

        ItineraryExpenseDto dto = ItineraryExpenseDto.builder()
                .payerId(9L).amount(new BigDecimal("100.00")).category("An").build();
        assertThrows(IllegalArgumentException.class, () -> itineraryService.addExpense(15L, dto, "owner@example.invalid"));
        verify(itineraryExpenseRepository, never()).save(any());
    }

    @Test
    void lg05_rejectsMissingPayerIdAndNegativeOrOverflowAmount() {
        User owner = user(1, "owner@example.invalid");
        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(15L, 1L)).thenReturn(true);
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> itineraryService.addExpense(15L,
                ItineraryExpenseDto.builder().payerId(99L).amount(new BigDecimal("10.00")).build(),
                "owner@example.invalid"));
        assertThrows(IllegalArgumentException.class, () -> itineraryService.addExpense(15L,
                ItineraryExpenseDto.builder().amount(new BigDecimal("-1.00")).build(),
                "owner@example.invalid"));
        assertThrows(IllegalArgumentException.class, () -> itineraryService.addExpense(15L,
                ItineraryExpenseDto.builder().amount(new BigDecimal("100000000000.00")).build(),
                "owner@example.invalid"));
        verify(itineraryExpenseRepository, never()).save(any());
    }

    @Test
    void lg06_rejectsInvertedDatesAndOutOfRangeDay() {
        User owner = user(1, "owner@example.invalid");
        when(userRepository.findByEmail("owner@example.invalid")).thenReturn(Optional.of(owner));

        ItineraryDto inverted = ItineraryDto.builder()
                .title("Bad")
                .destination("Hue")
                .startDate(LocalDate.of(2026, 5, 10))
                .endDate(LocalDate.of(2026, 5, 1))
                .build();
        assertThrows(IllegalArgumentException.class,
                () -> itineraryService.createItinerary(inverted, "owner@example.invalid"));

        Itinerary trip = publicTrip(owner);
        when(itineraryRepository.findById(15L)).thenReturn(Optional.of(trip));
        when(itineraryMemberRepository.findByItineraryIdAndUserId(15L, 1L))
                .thenReturn(Optional.of(ItineraryMember.builder().role("OWNER").user(owner).itinerary(trip).build()));

        assertThrows(IllegalArgumentException.class, () -> itineraryService.addDetail(15L,
                ItineraryDetailDto.builder().locationName("Day 9").dayNumber(9).build(),
                "owner@example.invalid"));
        assertThrows(IllegalArgumentException.class, () -> itineraryService.reorderDetails(15L,
                List.of(ReorderItineraryDetailRequest.builder().detailId(1L).dayNumber(9).visitOrder(1).build()),
                "owner@example.invalid"));
    }

    @Test
    void lg18_pagedSummariesAreOptInAndKeepOldList() {
        User owner = user(1, "owner@example.invalid");
        Itinerary trip = publicTrip(owner);
        lenient().when(itineraryRepository.findPublicWithCreator()).thenReturn(List.of(trip));
        lenient().when(itineraryMemberRepository.findByItinerary(trip)).thenReturn(List.of());
        when(itineraryRepository.findPublicPage(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(trip)));

        List<ItineraryDto> list = itineraryService.getAllItineraries(true, null);
        assertEquals(1, list.size());

        PagedResponse<ItineraryDto> page = itineraryService.getAllItinerariesPaged(true, null, 0, 10);
        assertEquals(1, page.getItems().size());
        assertEquals(0, page.getPage());
        assertEquals(1, page.getTotalElements());
    }

    @Test
    void lg18_pagedPersonalIncludesOwnedAndMembership() {
        User member = user(2, "member@example.invalid");
        User owner = user(1, "owner@example.invalid");
        Itinerary owned = publicTrip(member);
        owned.setId(21L);
        Itinerary joined = publicTrip(owner);
        joined.setId(22L);
        joined.setIsPublic(false);

        when(userRepository.findByEmail("member@example.invalid")).thenReturn(Optional.of(member));
        when(itineraryRepository.findOwnedOrMemberPage(eq(2L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(owned, joined)));

        PagedResponse<ItineraryDto> page = itineraryService.getItinerariesForUserPaged("member@example.invalid", 0, 10);
        assertEquals(2, page.getItems().size());
        assertTrue(page.getItems().stream().anyMatch(d -> Long.valueOf(22L).equals(d.getId())));
        verify(itineraryRepository).findOwnedOrMemberPage(eq(2L), any(Pageable.class));
        verify(itineraryRepository, never()).findByCreatorOrderByCreatedAtDesc(any(User.class));
        verify(itineraryMemberRepository, never()).findByUserId(anyLong());
    }

    @Test
    void lg18_pagedAllUsesDbFilterNotInMemorySlice() {
        User viewer = user(2, "member@example.invalid");
        Itinerary publicOne = publicTrip(user(1, "owner@example.invalid"));
        when(userRepository.findByEmail("member@example.invalid")).thenReturn(Optional.of(viewer));
        when(itineraryRepository.findPublicOwnedOrMemberPage(eq(2L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(publicOne)));

        PagedResponse<ItineraryDto> page = itineraryService.getAllItinerariesPaged(false, "member@example.invalid", 0, 10);
        assertEquals(1, page.getItems().size());
        verify(itineraryRepository).findPublicOwnedOrMemberPage(eq(2L), any(Pageable.class));
        verify(itineraryRepository, never()).findPublicWithCreator();
        verify(itineraryRepository, never()).findAllWithCreator();
    }
}
