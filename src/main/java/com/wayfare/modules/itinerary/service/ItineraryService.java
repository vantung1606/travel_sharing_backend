package com.wayfare.modules.itinerary.service;

import com.wayfare.common.dto.PagedResponse;
import com.wayfare.modules.itinerary.dto.ItineraryMemberDto;
import com.wayfare.modules.itinerary.dto.BudgetSummaryDto;
import com.wayfare.modules.itinerary.dto.ItineraryDto;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.itinerary.dto.ItineraryExpenseDto;
import com.wayfare.modules.itinerary.dto.AiTripGenerateRequest;
import com.wayfare.modules.itinerary.dto.ItineraryDetailDto;
import com.wayfare.modules.itinerary.dto.ReorderItineraryDetailRequest;

import com.wayfare.entity.*;
import jakarta.servlet.http.HttpServletRequest;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.ItineraryDetailRepository;
import com.wayfare.repository.ItineraryMemberRepository;
import com.wayfare.repository.ItineraryExpenseRepository;
import com.wayfare.repository.UserRepository;
import com.wayfare.repository.PlaceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ItineraryService {

    private final ItineraryRepository itineraryRepository;
    private final ItineraryDetailRepository itineraryDetailRepository;
    private final ItineraryMemberRepository itineraryMemberRepository;
    private final ItineraryExpenseRepository itineraryExpenseRepository;
    private final UserRepository userRepository;
    private final PlaceRepository placeRepository;
    private final NotificationService notificationService;
    private final ActivityLogService activityLogService;
    private final com.wayfare.repository.PostRepository postRepository;
    private final com.wayfare.repository.ChatRoomRepository chatRoomRepository;
    private final com.wayfare.repository.ChatMemberRepository chatMemberRepository;
    private final com.wayfare.repository.ChatMessageRepository chatMessageRepository;
    private final com.wayfare.modules.user.service.UserTierSyncService userTierSyncService;

    @Transactional(readOnly = true)
    public List<ItineraryDto> getItinerariesForUser(String email) {
        log.info("Fetching itineraries for user: {}", email);
        if (email == null || email.isBlank()) {
            return java.util.Collections.emptyList();
        }
        User user = userRepository.findByEmail(email.trim()).orElse(null);
        if (user == null) {
            return java.util.Collections.emptyList();
        }
        List<Itinerary> owned = itineraryRepository.findByCreatorOrderByCreatedAtDesc(user);
        List<ItineraryMember> memberships = itineraryMemberRepository.findByUserId(user.getId());
        java.util.LinkedHashMap<Long, Itinerary> mergedMap = new java.util.LinkedHashMap<>();
        for (Itinerary it : owned) {
            mergedMap.put(it.getId(), it);
        }
        for (ItineraryMember m : memberships) {
            if (m.getItinerary() != null && m.getItinerary().getId() != null) {
                mergedMap.putIfAbsent(m.getItinerary().getId(), m.getItinerary());
            }
        }
        List<Itinerary> list = new ArrayList<>(mergedMap.values());
        list.sort((a, b) -> {
            if (a.getCreatedAt() == null && b.getCreatedAt() == null) return 0;
            if (a.getCreatedAt() == null) return 1;
            if (b.getCreatedAt() == null) return -1;
            return b.getCreatedAt().compareTo(a.getCreatedAt());
        });
        return list.stream().map(i -> {
            ItineraryDto dto = mapToSummaryDto(i, true);
            List<ItineraryDetail> details = itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(i);
            dto.setDetails(details.stream().map(this::mapDetailToDto).collect(Collectors.toList()));
            List<ItineraryMember> itMembers = itineraryMemberRepository.findByItinerary(i);
            dto.setMembers(itMembers.stream().map(m -> mapMemberToDto(m, true)).collect(Collectors.toList()));
            dto.setParticipantCount(resolveParticipantCount(i, itMembers));
            return dto;
        }).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ItineraryDto> getAllItineraries() {
        return getAllItineraries(null, null);
    }

    @Transactional(readOnly = true)
    public List<ItineraryDto> getAllItineraries(Boolean isPublicOnly, String viewerEmail) {
        log.info("Fetching itineraries: isPublicOnly={}, viewerEmail={}", isPublicOnly, viewerEmail);

        if (Boolean.TRUE.equals(isPublicOnly)) {
            return mapSummaries(itineraryRepository.findPublicWithCreator(), resolveViewer(viewerEmail));
        }

        boolean canViewAll = false;
        boolean isAdminViewer = false;
        User viewer = null;
        if (viewerEmail != null && !viewerEmail.isBlank()) {
            viewer = userRepository.findByEmail(viewerEmail.trim()).orElse(null);
            isAdminViewer = viewer != null && viewer.getRoles() != null && viewer.getRoles().stream()
                    .anyMatch(r -> "ROLE_ADMIN".equalsIgnoreCase(r.getName()));
            if (isAdminViewer || hasAuthorityFor(viewerEmail, "ITINERARIES_VIEW")) {
                canViewAll = true;
            }
        }

        List<Itinerary> list;
        if (canViewAll) {
            list = itineraryRepository.findAllWithCreator();
            if (!isAdminViewer && viewer != null) {
                Long viewerId = viewer.getId();
                Set<Long> memberItineraryIds = itineraryMemberRepository.findByUserId(viewerId).stream()
                        .map(member -> member.getItinerary() != null ? member.getItinerary().getId() : null)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                list = list.stream()
                        .filter(itinerary -> Boolean.TRUE.equals(itinerary.getIsPublic())
                                || (itinerary.getCreator() != null && viewerId.equals(itinerary.getCreator().getId()))
                                || memberItineraryIds.contains(itinerary.getId()))
                        .collect(Collectors.toList());
            }
        } else if (viewerEmail != null && !viewerEmail.isBlank()) {
            List<Itinerary> publicList = itineraryRepository.findPublicWithCreator();
            List<Itinerary> myList = itineraryRepository.findByCreatorEmailOrderByCreatedAtDesc(viewerEmail.trim());
            java.util.LinkedHashMap<Long, Itinerary> map = new java.util.LinkedHashMap<>();
            for (Itinerary it : myList) map.put(it.getId(), it);
            for (Itinerary it : publicList) map.putIfAbsent(it.getId(), it);
            list = new ArrayList<>(map.values());
            list.sort((a, b) -> {
                if (a.getCreatedAt() == null && b.getCreatedAt() == null) return 0;
                if (a.getCreatedAt() == null) return 1;
                if (b.getCreatedAt() == null) return -1;
                return b.getCreatedAt().compareTo(a.getCreatedAt());
            });
        } else {
            list = itineraryRepository.findPublicWithCreator();
        }

        return mapSummaries(list, viewer);
    }

    @Transactional(readOnly = true)
    public PagedResponse<ItineraryDto> getItinerariesForUserPaged(String email, int page, int size) {
        User user = (email == null || email.isBlank()) ? null : userRepository.findByEmail(email.trim()).orElse(null);
        if (user == null) {
            return emptyPage(page, size);
        }
        Pageable pageable = pageableOf(page, size);
        Page<Itinerary> pageResult = itineraryRepository.findOwnedOrMemberPage(user.getId(), pageable);
        return toPagedResponse(pageResult.map(i -> mapToSummaryDto(i, true)));
    }

    @Transactional(readOnly = true)
    public PagedResponse<ItineraryDto> getAllItinerariesPaged(Boolean isPublicOnly, String viewerEmail, int page, int size) {
        Pageable pageable = pageableOf(page, size);
        User viewer = resolveViewer(viewerEmail);
        if (Boolean.TRUE.equals(isPublicOnly) || viewer == null) {
            return toPagedResponse(itineraryRepository.findPublicPage(pageable)
                    .map(i -> mapToSummaryDto(i, isInsider(i, viewer))));
        }
        boolean isAdminViewer = viewer.getRoles() != null && viewer.getRoles().stream()
                .anyMatch(r -> "ROLE_ADMIN".equalsIgnoreCase(r.getName()));
        if (isAdminViewer || hasAuthorityFor(viewerEmail, "ITINERARIES_VIEW")) {
            return toPagedResponse(itineraryRepository.findAll(pageable)
                    .map(i -> mapToSummaryDto(i, true)));
        }
        return toPagedResponse(itineraryRepository.findPublicOwnedOrMemberPage(viewer.getId(), pageable)
                .map(i -> mapToSummaryDto(i, isInsider(i, viewer))));
    }

    @Transactional(readOnly = true)
    public ItineraryDto getItineraryById(Long id, String email) {
        log.info("Fetching itinerary detail for id: {} requested by: {}", id, email);
        Itinerary itinerary = itineraryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + id));

        requireCanViewPrivateItinerary(itinerary, email);
        User viewer = resolveViewer(email);
        boolean insider = isInsider(itinerary, viewer);

        ItineraryDto dto = mapToSummaryDto(itinerary, insider);

        List<ItineraryDetail> details = itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(itinerary);
        dto.setDetails(details.stream().map(this::mapDetailToDto).collect(Collectors.toList()));

        List<ItineraryMember> members = itineraryMemberRepository.findByItinerary(itinerary);
        dto.setParticipantCount(resolveParticipantCount(itinerary, members));
        dto.setMembers(members.stream().map(m -> mapMemberToDto(m, insider)).collect(Collectors.toList()));

        if (insider) {
            List<ItineraryExpense> expenses = itineraryExpenseRepository.findByItineraryOrderByCreatedAtDesc(itinerary);
            dto.setExpenses(expenses.stream().map(this::mapExpenseToDto).collect(Collectors.toList()));
            dto.setBudgetSummary(getBudgetSummary(id));
        } else {
            dto.setExpenses(List.of());
            dto.setBudgetSummary(null);
        }

        return dto;
    }

    private static final BigDecimal MAX_DECIMAL_12_2 = new BigDecimal("9999999999.99");

    private String clampString(String value, int maxLength) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private BigDecimal clampCost(BigDecimal value) {
        if (value == null) return null;
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            log.warn("Negative cost value '{}' clamped to 0", value);
            return BigDecimal.ZERO;
        }
        if (value.compareTo(MAX_DECIMAL_12_2) > 0) {
            log.warn("Cost value '{}' exceeds DECIMAL(12,2) limit, clamped to {}", value, MAX_DECIMAL_12_2);
            return MAX_DECIMAL_12_2;
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional
    public ItineraryDto createItinerary(ItineraryDto request, String creatorEmail) {
        return createItinerary(request, creatorEmail, null);
    }

    @Transactional
    public ItineraryDto createItinerary(ItineraryDto request, String creatorEmail, HttpServletRequest httpRequest) {
        log.info("Creating new itinerary: title='{}', destination='{}' by user='{}'",
                request.getTitle(), request.getDestination(), creatorEmail);

        User creator = getUserByEmail(creatorEmail);
        requireValidDateRange(request.getStartDate(), request.getEndDate());

        Itinerary itinerary = Itinerary.builder()
                .creator(creator)
                .title(clampString(request.getTitle() != null ? request.getTitle() : "Chuyến đi mới", 200))
                .destination(clampString(request.getDestination() != null ? request.getDestination() : "Việt Nam", 150))
                .startDate(request.getStartDate())
                .endDate(request.getEndDate())
                .budgetTotal(clampCost(request.getBudgetTotal() != null ? request.getBudgetTotal() : BigDecimal.valueOf(5000000)))
                .coverImageUrl(clampString(request.getCoverImageUrl(), 500))
                .isAiGenerated(Boolean.TRUE.equals(request.getIsAiGenerated()))
                .isPublic(request.getIsPublic() != null ? request.getIsPublic() : true)
                .status(clampString(request.getStatus() != null ? request.getStatus() : "ACTIVE", 30))
                .groupType(clampString(request.getGroupType() != null ? request.getGroupType() : "Cá nhân", 50))
                .travelStyle(clampString(request.getTravelStyle() != null ? request.getTravelStyle() : "Nghỉ dưỡng & Khám phá", 100))
                .build();

        Itinerary saved = itineraryRepository.save(itinerary);

        // Add creator as OWNER member
        ItineraryMember ownerMember = ItineraryMember.builder()
                .itinerary(saved)
                .user(creator)
                .role("OWNER")
                .build();
        itineraryMemberRepository.save(ownerMember);

        // Save initial details if provided (e.g. from AI trip planner)
        if (request.getDetails() != null && !request.getDetails().isEmpty()) {
            java.util.Set<String> seenSlots = new java.util.HashSet<>();
            for (ItineraryDetailDto d : request.getDetails()) {
                int targetDay = (d.getDayNumber() != null && d.getDayNumber() > 0) ? d.getDayNumber() : 1;
                requireDayInRange(saved, targetDay);
                if (d.getStartTime() != null) {
                    String slotKey = String.format("%d:%02d:%02d", targetDay, d.getStartTime().getHour(), d.getStartTime().getMinute());
                    if (!seenSlots.add(slotKey)) {
                        String msg = String.format(
                                "Khung giờ %02d:%02d của Ngày %d bị trùng trong lịch trình. Vui lòng chọn khung giờ khác.",
                                d.getStartTime().getHour(), d.getStartTime().getMinute(), targetDay);
                        throw new IllegalArgumentException(msg);
                    }
                }
                ItineraryDetail detail = ItineraryDetail.builder()
                        .itinerary(saved)
                        .locationName(clampString(d.getLocationName(), 150))
                        .locationAddress(clampString(d.getLocationAddress(), 255))
                        .category(clampString(d.getCategory(), 50))
                        .dayNumber(targetDay)
                        .dayTitle(clampString(d.getDayTitle(), 150))
                        .visitOrder(d.getVisitOrder() != null ? d.getVisitOrder() : 1)
                        .startTime(d.getStartTime())
                        .estimatedCost(clampCost(d.getEstimatedCost()))
                        .aiTip(d.getAiTip())
                        .transitInfo(clampString(d.getTransitInfo(), 150))
                        .note(d.getNote())
                        .build();
                if (d.getPlaceId() != null) {
                    placeRepository.findById(d.getPlaceId()).ifPresent(detail::setPlace);
                }
                itineraryDetailRepository.save(detail);
            }
        }

        log.info("Successfully created itinerary id: {}", saved.getId());
        userTierSyncService.syncUserTier(creator);

        // Trigger real notification for creator
        try {
            notificationService.sendNotification(
                    creator,
                    null,
                    Boolean.TRUE.equals(request.getIsAiGenerated()) ? "AI_READY" : "SYSTEM",
                    "Lịch trình '" + saved.getTitle() + "' đã được khởi tạo và lưu trữ thành công!",
                    "/itineraries?id=" + saved.getId()
            );
            activityLogService.recordLog(
                    creator,
                    Boolean.TRUE.equals(request.getIsAiGenerated()) ? "AI_PLANNER_GENERATE" : "CREATE_ITINERARY",
                    "Tạo lịch trình mới: '" + saved.getTitle() + "' (" + saved.getDestination() + ")",
                    httpRequest
            );
        } catch (Exception e) {
            log.warn("Failed to dispatch creation notification or activity log: {}", e.getMessage());
        }

        return getItineraryById(saved.getId(), creatorEmail);
    }

    @Transactional
    public ItineraryDto updateItinerary(Long id, ItineraryDto request, String email) {
        return updateItinerary(id, request, email, null);
    }

    @Transactional
    public ItineraryDto updateItinerary(Long id, ItineraryDto request, String email, HttpServletRequest httpRequest) {
        log.info("Updating itinerary id: {} by user: {}", id, email);
        Itinerary itinerary = itineraryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + id));

        User user = getUserByEmail(email);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(user.getId());
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ROLE_ADMIN".equalsIgnoreCase(r.getName()));
        boolean canModerate = isAdmin || hasAuthorityFor(email, "ITINERARIES_UPDATE");

        if (!isOwner && !canModerate) {
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền chỉnh sửa lịch trình này!");
        }

        boolean moderationOnly = !isOwner && !isAdmin;
        if (isOwner || isAdmin) {
            LocalDate nextStart = request.getStartDate() != null ? request.getStartDate() : itinerary.getStartDate();
            LocalDate nextEnd = request.getEndDate() != null ? request.getEndDate() : itinerary.getEndDate();
            requireValidDateRange(nextStart, nextEnd);
            if (request.getTitle() != null && !request.getTitle().isBlank()) itinerary.setTitle(clampString(request.getTitle(), 200));
            if (request.getDestination() != null && !request.getDestination().isBlank()) itinerary.setDestination(clampString(request.getDestination(), 150));
            if (request.getStartDate() != null) itinerary.setStartDate(request.getStartDate());
            if (request.getEndDate() != null) itinerary.setEndDate(request.getEndDate());
            requireExistingDetailsWithinRange(itinerary);
            if (request.getBudgetTotal() != null) itinerary.setBudgetTotal(clampCost(request.getBudgetTotal()));
            if (request.getCoverImageUrl() != null) itinerary.setCoverImageUrl(clampString(request.getCoverImageUrl(), 500));
            if (request.getGroupType() != null) itinerary.setGroupType(clampString(request.getGroupType(), 50));
            if (request.getTravelStyle() != null) itinerary.setTravelStyle(clampString(request.getTravelStyle(), 100));
            if (request.getStatus() != null) itinerary.setStatus(clampString(request.getStatus(), 30));
            if (request.getIsPublic() != null) itinerary.setIsPublic(request.getIsPublic());
        } else {
            requireCanViewPrivateItinerary(itinerary, email);
            if (!Boolean.TRUE.equals(itinerary.getIsPublic()) || !Boolean.FALSE.equals(request.getIsPublic())) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Người giám sát chỉ có thể ẩn lịch trình đang công khai."
                );
            }
            itinerary.setIsPublic(false);
        }

        Itinerary saved = itineraryRepository.save(itinerary);
        if (request.getTitle() != null && !request.getTitle().isBlank()) {
            List<com.wayfare.entity.ChatRoom> linkedRooms = chatRoomRepository.findAllByItineraryId(saved.getId());
            for (com.wayfare.entity.ChatRoom room : linkedRooms) {
                room.setName(clampString("Nhóm chuyến đi: " + saved.getTitle(), 100));
                chatRoomRepository.save(room);
            }
        }
        try {
            activityLogService.recordLog(
                    user,
                    "UPDATE_ITINERARY",
                    "Cập nhật thông tin lịch trình: '" + saved.getTitle() + "' (" + saved.getDestination() + ")",
                    httpRequest
            );
        } catch (Exception e) {
            log.warn("Non-critical error logging itinerary update: {}", e.getMessage());
        }
        log.info("Successfully updated itinerary id: {}", saved.getId());
        return moderationOnly ? mapToSummaryDto(saved) : getItineraryById(saved.getId(), email);
    }

    @Transactional
    public ItineraryDto toggleVisibility(Long id, Boolean isPublic, String email) {
        return toggleVisibility(id, isPublic, email, null);
    }

    @Transactional
    public ItineraryDto toggleVisibility(Long id, Boolean isPublic, String email, HttpServletRequest httpRequest) {
        log.info("Toggling visibility for itinerary id: {} to {} by user: {}", id, isPublic, email);
        Itinerary itinerary = itineraryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch trình với id: " + id));

        User user = getUserByEmail(email);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(user.getId());
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ROLE_ADMIN".equalsIgnoreCase(r.getName()));
        boolean canModerate = isAdmin || hasAuthorityFor(email, "ITINERARIES_UPDATE");

        if (!isOwner && !canModerate) {
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền thay đổi trạng thái công khai của lịch trình này!");
        }

        boolean moderationOnly = !isOwner && !isAdmin;
        if (moderationOnly) {
            requireCanViewPrivateItinerary(itinerary, email);
            boolean asksToPublish = Boolean.TRUE.equals(isPublic)
                    || (isPublic == null && !Boolean.TRUE.equals(itinerary.getIsPublic()));
            if (!Boolean.TRUE.equals(itinerary.getIsPublic()) || asksToPublish) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Người giám sát chỉ có thể ẩn lịch trình đang công khai; Admin có thể khôi phục lịch trình."
                );
            }
            itinerary.setIsPublic(false);
        } else if (isPublic != null) {
            itinerary.setIsPublic(isPublic);
        } else {
            itinerary.setIsPublic(!Boolean.TRUE.equals(itinerary.getIsPublic()));
        }

        Itinerary saved = itineraryRepository.save(itinerary);
        try {
            activityLogService.recordLog(
                    user,
                    "ITINERARY_VISIBILITY_CHANGE",
                    "Chuyển chế độ lịch trình '" + saved.getTitle() + "' sang: " + (Boolean.TRUE.equals(saved.getIsPublic()) ? "CÔNG KHAI" : "RIÊNG TƯ"),
                    httpRequest
            );
        } catch (Exception ex) {
            log.warn("Non-critical activity log error: {}", ex.getMessage());
        }

        return moderationOnly ? mapToSummaryDto(saved) : getItineraryById(saved.getId(), email);
    }

    @Transactional
    public void deleteItinerary(Long id, String email) {
        log.info("Deleting itinerary id: {} by user: {}", id, email);
        Itinerary itinerary = itineraryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + id));
        User user = getUserByEmail(email);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(user.getId());
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        if (!isOwner && !isAdmin && !hasAuthorityFor(email, "ITINERARIES_DELETE")) {
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền xóa lịch trình này.");
        }
        if (!isOwner && !isAdmin && !Boolean.TRUE.equals(itinerary.getIsPublic())) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Người giám sát chỉ có thể xóa lịch trình đang công khai."
            );
        }

        // Unlink any community posts referencing this itinerary so they remain intact
        postRepository.unlinkItinerary(id);

        // Cascade delete all group chat rooms (messages + members + room) linked to this itinerary
        List<com.wayfare.entity.ChatRoom> linkedRooms = chatRoomRepository.findAllByItineraryId(id);
        for (com.wayfare.entity.ChatRoom room : linkedRooms) {
            log.info("Cascade deleting linked chat room id: {} for itinerary id: {}", room.getId(), id);
            chatMessageRepository.deleteByChatRoomId(room.getId());
            chatMemberRepository.deleteByChatRoomId(room.getId());
            chatRoomRepository.delete(room);
        }

        // Cascade delete child entities
        itineraryMemberRepository.deleteByItineraryId(id);
        itineraryDetailRepository.deleteByItineraryId(id);
        itineraryExpenseRepository.deleteByItineraryId(id);
        itineraryRepository.delete(itinerary);
        log.info("Successfully deleted itinerary id: {}", id);
    }

    private void ensureNoTimeConflict(Long itineraryId, int dayNumber, java.time.LocalTime startTime, Long excludeDetailId) {
        if (itineraryId == null || startTime == null) return;
        List<ItineraryDetail> existing = itineraryDetailRepository.findByItineraryIdOrderByDayNumberAscVisitOrderAsc(itineraryId);
        for (ItineraryDetail d : existing) {
            if (excludeDetailId != null && excludeDetailId.equals(d.getId())) continue;
            if (d.getDayNumber() == null || d.getDayNumber() != dayNumber) continue;
            if (d.getStartTime() == null) continue;
            if (d.getStartTime().getHour() == startTime.getHour()
                    && d.getStartTime().getMinute() == startTime.getMinute()) {
                String existingName = d.getLocationName() != null && !d.getLocationName().isBlank()
                        ? d.getLocationName() : "Điểm dừng đã có";
                String msg = String.format(
                        "Khung giờ %02d:%02d của Ngày %d đã có hoạt động \"%s\". Vui lòng chọn khung giờ khác.",
                        startTime.getHour(), startTime.getMinute(), dayNumber, existingName);
                log.warn("Time conflict detected in itinerary {}: {}", itineraryId, msg);
                throw new IllegalArgumentException(msg);
            }
        }
    }

    private void reindexDayByStartTime(Long itineraryId, int dayNumber) {
        if (itineraryId == null) return;
        List<ItineraryDetail> dayStops = itineraryDetailRepository
                .findByItineraryIdOrderByDayNumberAscVisitOrderAsc(itineraryId)
                .stream()
                .filter(d -> d.getDayNumber() != null && d.getDayNumber() == dayNumber)
                .sorted(java.util.Comparator
                        .comparing(ItineraryDetail::getStartTime, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                        .thenComparing(d -> d.getVisitOrder() != null ? d.getVisitOrder() : Integer.MAX_VALUE)
                        .thenComparing(d -> d.getId() != null ? d.getId() : Long.MAX_VALUE))
                .toList();

        List<ItineraryDetail> changed = new java.util.ArrayList<>();
        for (int i = 0; i < dayStops.size(); i++) {
            int expectedOrder = i + 1;
            ItineraryDetail stop = dayStops.get(i);
            if (!Integer.valueOf(expectedOrder).equals(stop.getVisitOrder())) {
                stop.setVisitOrder(expectedOrder);
                changed.add(stop);
            }
        }
        if (!changed.isEmpty()) {
            itineraryDetailRepository.saveAll(changed);
            log.info("Auto-sorted {} stops by startTime in itinerary {} day {}", changed.size(), itineraryId, dayNumber);
        }
    }

    @Transactional
    public ItineraryDetailDto addDetail(Long itineraryId, ItineraryDetailDto dto, String email) {
        log.info("Adding detail stop to itinerary id: {} by user: {}", itineraryId, email);
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));
        requireCanEditItineraryDetails(itinerary, email);

        int targetDay = (dto.getDayNumber() != null && dto.getDayNumber() > 0) ? dto.getDayNumber() : 1;
        requireDayInRange(itinerary, targetDay);
        ensureNoTimeConflict(itineraryId, targetDay, dto.getStartTime(), null);
        int targetVisitOrder = (dto.getVisitOrder() != null && dto.getVisitOrder() > 0)
                ? dto.getVisitOrder()
                : itineraryDetailRepository.findByItineraryIdOrderByDayNumberAscVisitOrderAsc(itineraryId)
                    .stream()
                    .filter(d -> d.getDayNumber() != null && d.getDayNumber().equals(targetDay))
                    .mapToInt(d -> d.getVisitOrder() != null ? d.getVisitOrder() : 0)
                    .max()
                    .orElse(0) + 1;

        ItineraryDetail detail = ItineraryDetail.builder()
                .itinerary(itinerary)
                .locationName(clampString(dto.getLocationName(), 150))
                .locationAddress(clampString(dto.getLocationAddress(), 255))
                .category(clampString(dto.getCategory(), 50))
                .dayNumber(targetDay)
                .dayTitle(clampString(dto.getDayTitle(), 150))
                .visitOrder(targetVisitOrder)
                .startTime(dto.getStartTime())
                .estimatedCost(clampCost(dto.getEstimatedCost()))
                .aiTip(dto.getAiTip())
                .transitInfo(clampString(dto.getTransitInfo(), 150))
                .note(dto.getNote())
                .build();

        if (dto.getPlaceId() != null) {
            placeRepository.findById(dto.getPlaceId()).ifPresent(detail::setPlace);
        }

        ItineraryDetail saved = itineraryDetailRepository.save(detail);
        boolean autoSort = (dto.getVisitOrder() == null || dto.getVisitOrder() <= 0) && saved.getStartTime() != null;
        if (autoSort) {
            itineraryDetailRepository.flush();
            reindexDayByStartTime(itineraryId, targetDay);
        }
        return mapDetailToDto(saved);
    }

    @Transactional
    public ItineraryDetailDto updateDetail(Long detailId, ItineraryDetailDto dto, String email) {
        log.info("Updating detail stop id: {} by user: {}", detailId, email);
        ItineraryDetail detail = itineraryDetailRepository.findById(detailId)
                .orElseThrow(() -> new ResourceNotFoundException("Detail not found with id: " + detailId));
        requireCanEditItineraryDetails(detail.getItinerary(), email);

        Integer prevDay = detail.getDayNumber();
        java.time.LocalTime prevTime = detail.getStartTime();
        Long itineraryId = detail.getItinerary() != null ? detail.getItinerary().getId() : null;

        if (dto.getDayNumber() != null || dto.getStartTime() != null) {
            int nextDay = (dto.getDayNumber() != null && dto.getDayNumber() > 0)
                    ? dto.getDayNumber()
                    : (prevDay != null ? prevDay : 1);
            requireDayInRange(detail.getItinerary(), nextDay);
            java.time.LocalTime nextTime = dto.getStartTime() != null ? dto.getStartTime() : prevTime;
            ensureNoTimeConflict(itineraryId, nextDay, nextTime, detailId);
        }

        if (dto.getLocationName() != null) detail.setLocationName(clampString(dto.getLocationName(), 150));
        if (dto.getLocationAddress() != null) detail.setLocationAddress(clampString(dto.getLocationAddress(), 255));
        if (dto.getCategory() != null) detail.setCategory(clampString(dto.getCategory(), 50));
        if (dto.getDayNumber() != null && dto.getDayNumber() > 0) detail.setDayNumber(dto.getDayNumber());
        if (dto.getDayTitle() != null) detail.setDayTitle(clampString(dto.getDayTitle(), 150));
        if (dto.getVisitOrder() != null) detail.setVisitOrder(dto.getVisitOrder());
        if (dto.getStartTime() != null) detail.setStartTime(dto.getStartTime());
        if (dto.getEstimatedCost() != null) detail.setEstimatedCost(clampCost(dto.getEstimatedCost()));
        if (dto.getAiTip() != null) detail.setAiTip(dto.getAiTip());
        if (dto.getTransitInfo() != null) detail.setTransitInfo(clampString(dto.getTransitInfo(), 150));
        if (dto.getNote() != null) detail.setNote(dto.getNote());
        if (dto.getPlaceId() != null) {
            if (dto.getPlaceId() <= 0) {
                detail.setPlace(null);
            } else {
                placeRepository.findById(dto.getPlaceId()).ifPresent(detail::setPlace);
            }
        }

        ItineraryDetail saved = itineraryDetailRepository.save(detail);
        boolean dayChanged = prevDay != null && saved.getDayNumber() != null && !prevDay.equals(saved.getDayNumber());
        boolean timeChanged = !java.util.Objects.equals(prevTime, saved.getStartTime());
        if (dto.getVisitOrder() == null && (dayChanged || timeChanged)) {
            itineraryDetailRepository.flush();
            if (dayChanged) {
                reindexDayByStartTime(itineraryId, prevDay);
            }
            if (saved.getDayNumber() != null && saved.getStartTime() != null) {
                reindexDayByStartTime(itineraryId, saved.getDayNumber());
            }
        }
        return mapDetailToDto(saved);
    }

    @Transactional
    public void deleteDetail(Long detailId, String email) {
        log.info("Deleting detail stop id: {} by user: {}", detailId, email);
        ItineraryDetail detail = itineraryDetailRepository.findById(detailId)
                .orElseThrow(() -> new ResourceNotFoundException("Detail not found with id: " + detailId));
        requireCanEditItineraryDetails(detail.getItinerary(), email);
        itineraryDetailRepository.delete(detail);
    }

    @Transactional
    public List<ItineraryDetailDto> reorderDetails(Long itineraryId, List<ReorderItineraryDetailRequest> items, String email) {
        log.info("Reordering details for itinerary id: {} requested by: {}", itineraryId, email);
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));

        requireCanEditItineraryDetails(itinerary, email);

        if (items != null && !items.isEmpty()) {
            for (ReorderItineraryDetailRequest item : items) {
                if (item.getDayNumber() != null) {
                    if (item.getDayNumber() <= 0) {
                        throw new IllegalArgumentException("Số ngày không hợp lệ (phải lớn hơn 0).");
                    }
                    requireDayInRange(itinerary, item.getDayNumber());
                }
                if (item.getDetailId() == null) continue;
                itineraryDetailRepository.findById(item.getDetailId()).ifPresent(detail -> {
                    if (detail.getItinerary() != null && detail.getItinerary().getId().equals(itineraryId)) {
                        if (item.getDayNumber() != null) {
                            detail.setDayNumber(item.getDayNumber());
                        }
                        if (item.getVisitOrder() != null) {
                            detail.setVisitOrder(item.getVisitOrder());
                        }
                        itineraryDetailRepository.save(detail);
                    }
                });
            }
        }

        List<ItineraryDetail> updatedList = itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(itinerary);
        // Kiểm tra chống trùng giờ sau khi đổi ngày/sắp xếp (nếu trùng sẽ rollback giao dịch)
        java.util.Set<String> seenSlots = new java.util.HashSet<>();
        for (ItineraryDetail d : updatedList) {
            if (d.getDayNumber() == null || d.getStartTime() == null) continue;
            String slotKey = String.format("%d:%02d:%02d", d.getDayNumber(), d.getStartTime().getHour(), d.getStartTime().getMinute());
            if (!seenSlots.add(slotKey)) {
                String name = (d.getLocationName() != null && !d.getLocationName().isBlank()) ? d.getLocationName() : "Điểm dừng đã có";
                throw new IllegalArgumentException(String.format(
                        "Khung giờ %02d:%02d của Ngày %d bị trùng với \"%s\" sau khi sắp xếp.",
                        d.getStartTime().getHour(), d.getStartTime().getMinute(), d.getDayNumber(), name));
            }
        }
        return updatedList.stream().map(this::mapDetailToDto).collect(Collectors.toList());
    }

    @Transactional
    public ItineraryMemberDto addMember(Long itineraryId, String memberEmail, String role, String requesterEmail) {
        log.info("Adding member {} with role {} to itinerary {}", memberEmail, role, itineraryId);
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));

        User requester = getUserByEmail(requesterEmail);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(requester.getId());
        if (!isOwner) {
            throw new IllegalArgumentException("Chỉ chủ sở hữu lịch trình mới có quyền mời thành viên.");
        }

        String normalizedEmail = memberEmail == null ? "" : memberEmail.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalizedEmail.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng nhập email người dùng hợp lệ.");
        }

        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản với email: " + normalizedEmail));

        if (itinerary.getCreator() != null && itinerary.getCreator().getId().equals(user.getId())) {
            throw new IllegalArgumentException("Chủ sở hữu đã thuộc chuyến đi này.");
        }

        if (itineraryMemberRepository.existsByItineraryIdAndUserId(itineraryId, user.getId())) {
            throw new IllegalArgumentException("Người dùng đã là thành viên của chuyến đi này.");
        }

        ItineraryMember member = ItineraryMember.builder()
                .itinerary(itinerary)
                .user(user)
                .role(normalizeInviteRole(role))
                .build();

        ItineraryMember saved = itineraryMemberRepository.save(member);

        // Đồng bộ thành viên mới vào phòng chat nhóm của lịch trình (nếu đã tạo)
        for (com.wayfare.entity.ChatRoom room : chatRoomRepository.findAllByItineraryId(itineraryId)) {
            if (!chatMemberRepository.existsByChatRoomIdAndUserId(room.getId(), user.getId())) {
                chatMemberRepository.save(com.wayfare.entity.ChatMember.builder()
                        .chatRoom(room)
                        .user(user)
                        .role("MEMBER")
                        .build());
            }
        }

        // Gửi thông báo realtime cho thành viên được mời
        try {
            notificationService.sendNotification(
                    user,
                    requester,
                    "ITINERARY_INVITE",
                    (requester.getFullName() != null ? requester.getFullName() : requester.getEmail())
                            + " đã mời bạn đồng hành trong lịch trình \"" + itinerary.getTitle() + "\"!",
                    "/itineraries?id=" + itinerary.getId()
            );
        } catch (Exception e) {
            log.warn("Failed to send itinerary invite notification to {}: {}", user.getEmail(), e.getMessage());
        }

        return mapMemberToDto(saved);
    }

    @Transactional
    public void removeMember(Long itineraryId, Long userId, String requesterEmail) {
        log.info("Removing member userId {} from itinerary {}", userId, itineraryId);
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));
        User requester = getUserByEmail(requesterEmail);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(requester.getId());
        if (!isOwner && !requester.getId().equals(userId)) {
            throw new IllegalArgumentException("Bạn không có quyền xóa thành viên khỏi chuyến đi này.");
        }
        if (itinerary.getCreator() != null && itinerary.getCreator().getId().equals(userId)) {
            throw new IllegalArgumentException("Không thể xóa chủ sở hữu khỏi chuyến đi.");
        }
        itineraryMemberRepository.deleteByItineraryIdAndUserId(itineraryId, userId);

        // Đồng bộ xóa thành viên khỏi phòng chat nhóm của lịch trình (nếu có)
        for (com.wayfare.entity.ChatRoom room : chatRoomRepository.findAllByItineraryId(itineraryId)) {
            chatMemberRepository.deleteByChatRoomIdAndUserId(room.getId(), userId);
        }
    }

    @Transactional
    public ItineraryMemberDto updateMemberRole(Long itineraryId, Long userId, String role, String requesterEmail) {
        log.info("Updating member userId {} role to {} in itinerary {} by {}", userId, role, itineraryId, requesterEmail);
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));

        User requester = getUserByEmail(requesterEmail);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(requester.getId());
        if (!isOwner) {
            throw new IllegalArgumentException("Chỉ chủ sở hữu lịch trình mới có quyền thay đổi vai trò thành viên.");
        }
        if (itinerary.getCreator() != null && itinerary.getCreator().getId().equals(userId)) {
            throw new IllegalArgumentException("Không thể thay đổi vai trò của chủ sở hữu chuyến đi.");
        }

        String normalizedRole = normalizeInviteRole(role);
        ItineraryMember member = itineraryMemberRepository.findByItineraryIdAndUserId(itineraryId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Thành viên không tồn tại trong chuyến đi này."));

        member.setRole(normalizedRole);
        ItineraryMember saved = itineraryMemberRepository.save(member);
        return mapMemberToDto(saved);
    }

    @Transactional
    public ItineraryExpenseDto addExpense(Long itineraryId, ItineraryExpenseDto dto, String payerEmail) {
        log.info("Adding expense {} for itinerary {} by {}", dto.getAmount(), itineraryId, payerEmail);
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));

        User requester = getUserByEmail(payerEmail);
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(requester.getId());
        boolean isMember = itineraryMemberRepository.existsByItineraryIdAndUserId(itineraryId, requester.getId());
        if (!isOwner && !isMember) {
            throw new IllegalArgumentException("Chỉ chủ chuyến đi hoặc thành viên mới có thể ghi nhận chi tiêu.");
        }

        User payer;
        if (dto.getPayerId() != null) {
            payer = userRepository.findById(dto.getPayerId())
                    .orElseThrow(() -> new IllegalArgumentException("Người thanh toán không tồn tại."));
            if (!isTripParticipant(itinerary, payer)) {
                throw new IllegalArgumentException("Người thanh toán phải thuộc chuyến đi.");
            }
        } else {
            payer = requester;
        }

        ItineraryExpense expense = ItineraryExpense.builder()
                .itinerary(itinerary)
                .payer(payer)
                .amount(requireValidAmount(dto.getAmount()))
                .category(clampString(dto.getCategory() != null ? dto.getCategory() : "Khác", 50))
                .description(clampString(dto.getDescription(), 255))
                .receiptImageUrl(clampString(dto.getReceiptImageUrl(), 500))
                .build();

        ItineraryExpense saved = itineraryExpenseRepository.save(expense);
        return mapExpenseToDto(saved);
    }

    @Transactional
    public void deleteExpense(Long expenseId, String email) {
        log.info("Deleting expense id: {} by user: {}", expenseId, email);
        ItineraryExpense expense = itineraryExpenseRepository.findById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense not found with id: " + expenseId));
        User requester = getUserByEmail(email);
        boolean isOwner = expense.getItinerary() != null && expense.getItinerary().getCreator() != null
                && expense.getItinerary().getCreator().getId().equals(requester.getId());
        boolean isPayer = expense.getPayer() != null && expense.getPayer().getId().equals(requester.getId());
        if (!isOwner && !isPayer) {
            throw new IllegalArgumentException("Bạn không có quyền xóa khoản chi tiêu này.");
        }
        itineraryExpenseRepository.delete(expense);
    }

    @Transactional(readOnly = true)
    public BudgetSummaryDto getBudgetSummary(Long itineraryId) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));

        BigDecimal budgetTotal = itinerary.getBudgetTotal() != null ? itinerary.getBudgetTotal() : BigDecimal.ZERO;
        BigDecimal actualTotal = itineraryExpenseRepository.getTotalExpensesByItineraryId(itineraryId);
        if (actualTotal == null) actualTotal = BigDecimal.ZERO;

        BigDecimal remaining = budgetTotal.subtract(actualTotal);
        boolean isOver = actualTotal.compareTo(budgetTotal) > 0;
        double pct = budgetTotal.compareTo(BigDecimal.ZERO) > 0
                ? actualTotal.divide(budgetTotal, 4, RoundingMode.HALF_UP).doubleValue() * 100
                : 0.0;

        List<Object[]> categorySums = itineraryExpenseRepository.getExpensesByCategory(itineraryId);
        Map<String, BigDecimal> breakdown = new HashMap<>();
        for (Object[] row : categorySums) {
            String cat = (String) row[0];
            BigDecimal val = (BigDecimal) row[1];
            breakdown.put(cat != null ? cat : "Khác", val != null ? val : BigDecimal.ZERO);
        }

        return BudgetSummaryDto.builder()
                .itineraryId(itineraryId)
                .budgetTotal(budgetTotal)
                .actualTotal(actualTotal)
                .remainingBudget(remaining)
                .isOverBudget(isOver)
                .spentPercentage(pct)
                .breakdownByCategory(breakdown)
                .build();
    }

    @Transactional(readOnly = true)
    public BudgetSummaryDto getBudgetSummary(Long itineraryId, String viewerEmail) {
        Itinerary itinerary = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + itineraryId));
        requireCanViewPrivateItinerary(itinerary, viewerEmail);
        User viewer = resolveViewer(viewerEmail);
        if (!isInsider(itinerary, viewer)) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Chỉ thành viên chuyến đi mới xem được tổng hợp chi tiêu nội bộ.");
        }
        return getBudgetSummary(itineraryId);
    }

    // --- Private Mappers & Helpers ---

    private ItineraryDto mapToSummaryDto(Itinerary i) {
        return mapToSummaryDto(i, false);
    }

    private ItineraryDto mapToSummaryDto(Itinerary i, boolean includePrivate) {
        int durationDays = durationDays(i);
        List<ItineraryMember> members = itineraryMemberRepository.findByItinerary(i);

        return ItineraryDto.builder()
                .id(i.getId())
                .creatorId(i.getCreator() != null ? i.getCreator().getId() : null)
                .creatorName(i.getCreator() != null ? i.getCreator().getFullName() : "Wanderer")
                .creatorEmail(includePrivate && i.getCreator() != null ? i.getCreator().getEmail() : null)
                .creatorAvatar(i.getCreator() != null ? i.getCreator().getAvatarUrl() : null)
                .title(i.getTitle())
                .destination(i.getDestination())
                .startDate(i.getStartDate())
                .endDate(i.getEndDate())
                .durationDays(durationDays)
                .budgetTotal(i.getBudgetTotal())
                .participantCount(resolveParticipantCount(i, members))
                .coverImageUrl(i.getCoverImageUrl())
                .isAiGenerated(i.getIsAiGenerated())
                .isPublic(i.getIsPublic() != null ? i.getIsPublic() : true)
                .status(i.getStatus())
                .groupType(i.getGroupType() != null ? i.getGroupType() : "Cá nhân")
                .travelStyle(i.getTravelStyle() != null ? i.getTravelStyle() : "Nghỉ dưỡng & Khám phá")
                .createdAt(i.getCreatedAt())
                .updatedAt(i.getUpdatedAt())
                .build();
    }

    private ItineraryDetailDto mapDetailToDto(ItineraryDetail d) {
        return ItineraryDetailDto.builder()
                .id(d.getId())
                .itineraryId(d.getItinerary() != null ? d.getItinerary().getId() : null)
                .placeId(d.getPlace() != null ? d.getPlace().getId() : null)
                .locationName(d.getLocationName())
                .locationAddress(d.getLocationAddress())
                .category(d.getCategory())
                .dayNumber(d.getDayNumber())
                .dayTitle(d.getDayTitle())
                .visitOrder(d.getVisitOrder())
                .startTime(d.getStartTime())
                .estimatedCost(d.getEstimatedCost())
                .aiTip(d.getAiTip())
                .transitInfo(d.getTransitInfo())
                .note(d.getNote())
                .build();
    }

    private ItineraryMemberDto mapMemberToDto(ItineraryMember m) {
        return mapMemberToDto(m, true);
    }

    private ItineraryMemberDto mapMemberToDto(ItineraryMember m, boolean includeEmail) {
        return ItineraryMemberDto.builder()
                .id(m.getId())
                .itineraryId(m.getItinerary() != null ? m.getItinerary().getId() : null)
                .userId(m.getUser() != null ? m.getUser().getId() : null)
                .fullName(m.getUser() != null ? m.getUser().getFullName() : "")
                .email(includeEmail && m.getUser() != null ? m.getUser().getEmail() : null)
                .avatarUrl(m.getUser() != null ? m.getUser().getAvatarUrl() : null)
                .role(m.getRole())
                .joinedAt(m.getJoinedAt())
                .build();
    }

    private ItineraryExpenseDto mapExpenseToDto(ItineraryExpense e) {
        return ItineraryExpenseDto.builder()
                .id(e.getId())
                .itineraryId(e.getItinerary() != null ? e.getItinerary().getId() : null)
                .payerId(e.getPayer() != null ? e.getPayer().getId() : null)
                .payerName(e.getPayer() != null ? e.getPayer().getFullName() : "Thành viên")
                .amount(e.getAmount())
                .category(e.getCategory())
                .description(e.getDescription())
                .receiptImageUrl(e.getReceiptImageUrl())
                .createdAt(e.getCreatedAt())
                .build();
    }

    @Transactional
    public ItineraryDto cloneItinerary(Long sourceId, String requesterEmail) {
        return cloneItinerary(sourceId, requesterEmail, null);
    }

    @Transactional
    public ItineraryDto cloneItinerary(Long sourceId, String requesterEmail, HttpServletRequest httpRequest) {
        log.info("Cloning itinerary id: {} for user: {}", sourceId, requesterEmail);
        Itinerary source = itineraryRepository.findById(sourceId)
                .orElseThrow(() -> new ResourceNotFoundException("Itinerary not found with id: " + sourceId));

        User requester = getUserByEmail(requesterEmail);
        requireCanViewPrivateItinerary(source, requesterEmail);

        ItineraryDto dto = cloneItineraryContent(source, requester);

        try {
            notificationService.sendNotification(
                    requester,
                    null,
                    "SYSTEM",
                    "Bạn đã sao chép thành công chuyến đi: " + dto.getTitle(),
                    "/itineraries"
            );
            activityLogService.recordLog(
                    requester,
                    "CLONE_ITINERARY",
                    "Sao chép lịch trình: " + source.getTitle(),
                    httpRequest
            );
        } catch (Exception e) {
            log.warn("Non-critical error logging clone activity: {}", e.getMessage());
        }

        userTierSyncService.syncUserTier(requester);
        return dto;
    }

    /**
     * Shared clone used by itinerary clone and community post clone.
     * Preserves source duration (nights), details, OWNER membership and metadata.
     */
    @Transactional
    public ItineraryDto cloneItineraryContent(Itinerary source, User requester) {
        List<ItineraryDetail> sourceDetails = itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(source);
        LocalDate start = LocalDate.now().plusDays(7);
        long nights = 0;
        if (source.getStartDate() != null && source.getEndDate() != null) {
            nights = java.time.temporal.ChronoUnit.DAYS.between(source.getStartDate(), source.getEndDate());
            if (nights < 0) nights = 0;
        } else {
            int maxDay = sourceDetails.stream()
                    .map(ItineraryDetail::getDayNumber)
                    .filter(Objects::nonNull)
                    .mapToInt(Integer::intValue)
                    .max()
                    .orElse(1);
            nights = Math.max(1, maxDay) - 1L;
        }
        LocalDate end = start.plusDays(nights);

        String clonedTitle = clampString(
                source.getTitle() != null && source.getTitle().startsWith("[Sao chép]")
                        ? source.getTitle()
                        : "[Sao chép] " + (source.getTitle() != null ? source.getTitle() : "Lịch trình"),
                200
        );

        Itinerary cloned = Itinerary.builder()
                .creator(requester)
                .title(clonedTitle)
                .destination(clampString(source.getDestination(), 150))
                .startDate(start)
                .endDate(end)
                .budgetTotal(source.getBudgetTotal())
                .coverImageUrl(source.getCoverImageUrl())
                .isAiGenerated(source.getIsAiGenerated())
                .isPublic(false)
                .status("ACTIVE")
                .groupType(source.getGroupType())
                .travelStyle(source.getTravelStyle())
                .build();

        Itinerary saved = itineraryRepository.save(cloned);

        ItineraryMember owner = ItineraryMember.builder()
                .itinerary(saved)
                .user(requester)
                .role("OWNER")
                .build();
        itineraryMemberRepository.save(owner);

        List<ItineraryDetail> clonedDetails = new ArrayList<>();
        for (ItineraryDetail d : sourceDetails) {
            ItineraryDetail copy = ItineraryDetail.builder()
                    .itinerary(saved)
                    .place(d.getPlace())
                    .locationName(d.getLocationName())
                    .locationAddress(d.getLocationAddress())
                    .category(d.getCategory())
                    .dayNumber(d.getDayNumber())
                    .dayTitle(d.getDayTitle())
                    .visitOrder(d.getVisitOrder())
                    .startTime(d.getStartTime())
                    .estimatedCost(d.getEstimatedCost())
                    .aiTip(d.getAiTip())
                    .transitInfo(d.getTransitInfo())
                    .note(d.getNote())
                    .build();
            clonedDetails.add(itineraryDetailRepository.save(copy));
        }

        ItineraryDto dto = mapToSummaryDto(saved, true);
        dto.setDetails(clonedDetails.stream().map(this::mapDetailToDto).collect(Collectors.toList()));
        dto.setParticipantCount(1);
        return dto;
    }

    @Transactional
    public ItineraryDto aiQuickGenerate(AiTripGenerateRequest request, String requesterEmail) {
        return aiQuickGenerate(request, requesterEmail, null);
    }

    @Transactional
    public ItineraryDto aiQuickGenerate(AiTripGenerateRequest request, String requesterEmail, HttpServletRequest httpRequest) {
        log.info("AI Quick generating trip for dest='{}', budget='{}', style='{}', dur='{}' by='{}'",
                request.getDestination(), request.getBudget(), request.getStyle(), request.getDuration(), requesterEmail);

        User requester = getUserByEmail(requesterEmail);
        String destination = (request.getDestination() != null && !request.getDestination().isBlank())
                ? request.getDestination().trim()
                : "Đà Nẵng & Hội An";

        int daysCount = 3;
        if ("2d1n".equalsIgnoreCase(request.getDuration())) daysCount = 2;
        else if ("4d3n".equalsIgnoreCase(request.getDuration())) daysCount = 4;
        else if ("5d4n".equalsIgnoreCase(request.getDuration())) daysCount = 5;

        BigDecimal totalBudget;
        if (request.getBudgetAmount() != null) {
            totalBudget = request.getBudgetAmount();
        } else if ("luxury".equalsIgnoreCase(request.getBudget())) {
            totalBudget = BigDecimal.valueOf(8500000);
        } else if ("budget".equalsIgnoreCase(request.getBudget())) {
            totalBudget = BigDecimal.valueOf(2500000);
        } else {
            totalBudget = BigDecimal.valueOf(4500000);
        }

        String styleLabel = "Nghỉ dưỡng & Ẩm thực";
        if ("photo".equalsIgnoreCase(request.getStyle())) styleLabel = "Sống ảo & Văn hóa";
        else if ("nature".equalsIgnoreCase(request.getStyle())) styleLabel = "Trekking & Thiên nhiên";
        else if ("family".equalsIgnoreCase(request.getStyle())) styleLabel = "Gia đình & Thư giãn";

        String coverImage = "https://images.unsplash.com/photo-1528127269322-539801943592?auto=format&fit=crop&w=1200&q=85";
        String lowerDest = destination.toLowerCase();
        if (lowerDest.contains("đà nẵng") || lowerDest.contains("hội an")) {
            coverImage = "https://images.unsplash.com/photo-1559592413-7cec4d0cae2b?auto=format&fit=crop&w=1200&q=85";
        } else if (lowerDest.contains("đà lạt")) {
            coverImage = "https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1200&q=85";
        } else if (lowerDest.contains("phú quốc")) {
            coverImage = "https://images.unsplash.com/photo-1589394815804-964ed0be2eb5?auto=format&fit=crop&w=1200&q=85";
        } else if (lowerDest.contains("sapa") || lowerDest.contains("sa pa") || lowerDest.contains("mù cang")) {
            coverImage = "https://images.unsplash.com/photo-1528127269322-539801943592?auto=format&fit=crop&w=1200&q=85";
        } else if (lowerDest.contains("ninh bình")) {
            coverImage = "https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1200&q=85";
        }

        LocalDate startDate = LocalDate.now().plusDays(5);
        LocalDate endDate = startDate.plusDays(daysCount - 1);

        Itinerary itinerary = Itinerary.builder()
                .creator(requester)
                .title(clampString("Khám phá " + destination.replaceAll("(?i),\\s*Việt Nam$", "").trim() + " (" + daysCount + "N" + Math.max(1, daysCount - 1) + "Đ)", 200))
                .destination(clampString(destination, 150))
                .startDate(startDate)
                .endDate(endDate)
                .budgetTotal(clampCost(totalBudget))
                .coverImageUrl(clampString(coverImage, 500))
                .isAiGenerated(true)
                .status("ACTIVE")
                .groupType("Cá nhân")
                .travelStyle(clampString(styleLabel, 100))
                .build();

        Itinerary saved = itineraryRepository.save(itinerary);

        ItineraryMember owner = ItineraryMember.builder()
                .itinerary(saved)
                .user(requester)
                .role("OWNER")
                .build();
        itineraryMemberRepository.save(owner);

        List<ItineraryDetail> generatedDetails = new ArrayList<>();
        for (int day = 1; day <= daysCount; day++) {
            generatedDetails.add(itineraryDetailRepository.save(ItineraryDetail.builder()
                    .itinerary(saved)
                    .dayNumber(day)
                    .visitOrder(1)
                    .startTime(LocalTime.of(8, 30))
                    .locationName(day == 1 ? "Ăn sáng đặc sản địa phương & Cà phê phin" : (day == 2 ? "Đón bình minh & Thắng cảnh biểu tượng" : "Dạo chợ địa phương & Mua đặc sản làm quà"))
                    .category(day == 1 ? "Ẩm thực" : (day == 2 ? "Thắng cảnh" : "Mua sắm"))
                    .estimatedCost(BigDecimal.valueOf(150000))
                    .aiTip("AI gợi ý khởi hành lúc 8:30 để thời tiết mát mẻ và vắng khách hơn.")
                    .transitInfo("Taxi / Xe máy ~ 10 phút")
                    .note("Gu trải nghiệm: " + styleLabel)
                    .build()));

            generatedDetails.add(itineraryDetailRepository.save(ItineraryDetail.builder()
                    .itinerary(saved)
                    .dayNumber(day)
                    .visitOrder(2)
                    .startTime(LocalTime.of(14, 0))
                    .locationName(day == 1 ? "Check-in khách sạn & Khám phá danh lam thắng cảnh" : (day == 2 ? "Trải nghiệm văn hoá & Hoạt động dã ngoại outdoor" : "Check-out & Thưởng thức trà chiều ngắm cảnh"))
                    .category("Khám phá")
                    .estimatedCost(BigDecimal.valueOf(350000))
                    .aiTip("Đặt vé trước qua đối tác Wayfare để tiết kiệm 15% chi phí.")
                    .transitInfo("Đi bộ hoặc xe ôm công nghệ")
                    .note("Điểm chụp hình đẹp chuẩn phong cách " + styleLabel)
                    .build()));

            generatedDetails.add(itineraryDetailRepository.save(ItineraryDetail.builder()
                    .itinerary(saved)
                    .dayNumber(day)
                    .visitOrder(3)
                    .startTime(LocalTime.of(18, 30))
                    .locationName(day == 1 ? "Phố ẩm thực đêm & Thưởng thức hải sản/đặc sản" : (day == 2 ? "Chill quán cà phê acoustic / Bar ngắm hoàng hôn" : "Tiệc tối chia tay & Chuẩn bị hành lý"))
                    .category("Ẩm thực & Giải trí")
                    .estimatedCost(BigDecimal.valueOf(450000))
                    .aiTip("Nên đặt bàn trước khung giờ cao điểm để có vị trí ngắm view đẹp nhất.")
                    .transitInfo("Đi dạo bộ trung tâm")
                    .note("Trải nghiệm không khí đêm rực rỡ")
                    .build()));
        }

        try {
            notificationService.sendNotification(
                    requester,
                    null,
                    "SYSTEM",
                    "WanderAI đã khởi tạo thành công lịch trình: " + saved.getTitle() + "!",
                    "/itineraries"
            );
            activityLogService.recordLog(
                    requester,
                    "AI_GENERATE_ITINERARY",
                    "Khởi tạo lộ trình AI: " + saved.getTitle(),
                    httpRequest
            );
        } catch (Exception e) {
            log.warn("Non-critical error logging AI generation: {}", e.getMessage());
        }

        userTierSyncService.syncUserTier(requester);
        ItineraryDto dto = mapToSummaryDto(saved);
        dto.setDetails(generatedDetails.stream().map(this::mapDetailToDto).collect(Collectors.toList()));
        return dto;
    }

    public User getUserByEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để thực hiện thao tác này!");
        }
        return userRepository.findByEmail(email.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với email: " + email));
    }

    private boolean hasAuthorityFor(String email, String permission) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.isAuthenticated()
                && email.equalsIgnoreCase(authentication.getName())
                && authentication.getAuthorities().stream()
                .anyMatch(authority -> permission.equals(authority.getAuthority()));
    }

    private void requireCanViewPrivateItinerary(Itinerary itinerary, String email) {
        if (Boolean.TRUE.equals(itinerary.getIsPublic())) return;
        User viewer = (email == null || email.isBlank())
                ? null
                : userRepository.findByEmail(email.trim()).orElse(null);
        boolean isOwner = viewer != null && itinerary.getCreator() != null
                && itinerary.getCreator().getId().equals(viewer.getId());
        boolean isAdmin = viewer != null && viewer.getRoles() != null && viewer.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        boolean isMember = viewer != null
                && itineraryMemberRepository.existsByItineraryIdAndUserId(itinerary.getId(), viewer.getId());
        boolean isSharedInChat = viewer != null && (
                chatRoomRepository.existsUserInLinkedRoom(itinerary.getId(), viewer.getId())
                || isItinerarySharedInUserChatRooms(itinerary.getId(), viewer.getId())
        );
        if (!isOwner && !isAdmin && !isMember && !isSharedInChat) {
            throw new ResourceNotFoundException("Itinerary not found with id: " + itinerary.getId());
        }
    }

    private boolean isItinerarySharedInUserChatRooms(Long itineraryId, Long userId) {
        if (itineraryId == null || userId == null) return false;
        List<String> contents = chatMessageRepository.findSharedItineraryContentsByUserId(userId);
        if (contents == null || contents.isEmpty()) return false;
        java.util.regex.Pattern idPattern = java.util.regex.Pattern.compile("\"id\"\\s*:\\s*\"?(\\d+)\"?");
        String target = String.valueOf(itineraryId);
        for (String content : contents) {
            if (content == null || content.isBlank()) continue;
            java.util.regex.Matcher m = idPattern.matcher(content);
            if (m.find() && target.equals(m.group(1))) {
                return true;
            }
        }
        return false;
    }

    private void requireCanEditItineraryDetails(Itinerary itinerary, String email) {
        User user = getUserByEmail(email);
        boolean isOwner = itinerary != null && itinerary.getCreator() != null
                && itinerary.getCreator().getId().equals(user.getId());
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        boolean isEditor = itinerary != null && itinerary.getId() != null
                && itineraryMemberRepository.findByItineraryIdAndUserId(itinerary.getId(), user.getId())
                .map(member -> "EDITOR".equalsIgnoreCase(member.getRole()))
                .orElse(false);
        if (!isOwner && !isAdmin && !isEditor) {
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền chỉnh sửa lịch trình này!");
        }
    }

    private User resolveViewer(String email) {
        if (email == null || email.isBlank()) return null;
        return userRepository.findByEmail(email.trim()).orElse(null);
    }

    private boolean isInsider(Itinerary itinerary, User viewer) {
        if (itinerary == null || viewer == null) return false;
        boolean isOwner = itinerary.getCreator() != null && itinerary.getCreator().getId().equals(viewer.getId());
        boolean isAdmin = viewer.getRoles() != null && viewer.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        boolean isMember = itinerary.getId() != null
                && itineraryMemberRepository.existsByItineraryIdAndUserId(itinerary.getId(), viewer.getId());
        return isOwner || isAdmin || isMember;
    }

    private boolean isTripParticipant(Itinerary itinerary, User user) {
        if (itinerary == null || user == null || user.getId() == null) return false;
        if (itinerary.getCreator() != null && user.getId().equals(itinerary.getCreator().getId())) {
            return true;
        }
        return itinerary.getId() != null
                && itineraryMemberRepository.existsByItineraryIdAndUserId(itinerary.getId(), user.getId());
    }

    private int durationDays(Itinerary i) {
        if (i.getStartDate() != null && i.getEndDate() != null && !i.getEndDate().isBefore(i.getStartDate())) {
            return (int) java.time.temporal.ChronoUnit.DAYS.between(i.getStartDate(), i.getEndDate()) + 1;
        }
        return 1;
    }

    private void requireValidDateRange(LocalDate start, LocalDate end) {
        if (start != null && end != null && end.isBefore(start)) {
            throw new IllegalArgumentException("Ngày kết thúc phải sau hoặc bằng ngày bắt đầu.");
        }
    }

    private void requireDayInRange(Itinerary itinerary, Integer dayNumber) {
        if (dayNumber == null) return;
        int max = durationDays(itinerary);
        if (dayNumber < 1 || dayNumber > max) {
            throw new IllegalArgumentException("Ngày hoạt động phải nằm trong " + max + " ngày của lịch trình.");
        }
    }

    private void requireExistingDetailsWithinRange(Itinerary itinerary) {
        int max = durationDays(itinerary);
        List<ItineraryDetail> details = itineraryDetailRepository.findByItineraryOrderByDayNumberAscVisitOrderAsc(itinerary);
        boolean outOfRange = details.stream()
                .anyMatch(d -> d.getDayNumber() != null && (d.getDayNumber() < 1 || d.getDayNumber() > max));
        if (outOfRange) {
            throw new IllegalArgumentException("Không thể thu hẹp ngày vì vẫn còn hoạt động ngoài khoảng thời gian mới.");
        }
    }

    private String normalizeInviteRole(String role) {
        if (role == null || role.isBlank()) return "VIEWER";
        String normalized = role.trim().toUpperCase(Locale.ROOT);
        if ("OWNER".equals(normalized)) {
            throw new IllegalArgumentException("Không thể gán quyền OWNER cho thành viên khác.");
        }
        if (!"EDITOR".equals(normalized) && !"VIEWER".equals(normalized)) {
            throw new IllegalArgumentException("Vai trò thành viên chỉ được EDITOR hoặc VIEWER.");
        }
        return normalized;
    }

    private BigDecimal requireValidAmount(BigDecimal value) {
        if (value == null) {
            throw new IllegalArgumentException("Số tiền chi tiêu không được để trống.");
        }
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Số tiền chi tiêu không được âm.");
        }
        if (value.scale() > 2) {
            throw new IllegalArgumentException("Số tiền chi tiêu tối đa 2 chữ số thập phân.");
        }
        if (value.compareTo(MAX_DECIMAL_12_2) > 0) {
            throw new IllegalArgumentException("Số tiền chi tiêu vượt quá giới hạn DECIMAL(12,2).");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private int resolveParticipantCount(Itinerary itinerary, List<ItineraryMember> members) {
        if (members != null && !members.isEmpty()) return members.size();
        return itinerary != null && itinerary.getCreator() != null ? 1 : 0;
    }

    private List<ItineraryDto> mapSummaries(List<Itinerary> list, User viewer) {
        return list.stream()
                .map(i -> mapToSummaryDto(i, isInsider(i, viewer)))
                .collect(Collectors.toList());
    }

    private Pageable pageableOf(int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 20 : Math.min(size, 100);
        return PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
    }

    private PagedResponse<ItineraryDto> emptyPage(int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 20 : Math.min(size, 100);
        return PagedResponse.<ItineraryDto>builder()
                .items(List.of())
                .page(safePage)
                .size(safeSize)
                .totalElements(0)
                .totalPages(0)
                .hasNext(false)
                .build();
    }

    private PagedResponse<ItineraryDto> toPagedResponse(Page<ItineraryDto> page) {
        return PagedResponse.<ItineraryDto>builder()
                .items(page.getContent())
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .hasNext(page.hasNext())
                .build();
    }
}


