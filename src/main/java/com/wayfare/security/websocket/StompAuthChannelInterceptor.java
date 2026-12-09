package com.wayfare.security.websocket;

import com.wayfare.entity.ChatRoom;
import com.wayfare.entity.User;
import com.wayfare.repository.ChatMemberRepository;
import com.wayfare.repository.ChatRoomRepository;
import com.wayfare.repository.ItineraryMemberRepository;
import com.wayfare.repository.UserRepository;
import com.wayfare.security.JwtTokenProvider;
import com.wayfare.security.TokenRevocationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.security.Principal;
import java.time.ZoneId;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
@Slf4j
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/room\\.(\\d+)(?:/(typing|read))?$");
    private static final Pattern USER_CHAT_ID = Pattern.compile("^/topic/user\\.(\\d+)\\.chat$");
    private static final Pattern USER_CHAT_EMAIL = Pattern.compile("^/topic/user\\.([^/]+)\\.chat$");
    private static final Pattern NOTIF_ID = Pattern.compile("^/topic/notifications\\.(\\d+)$");
    private static final Pattern NOTIF_EMAIL = Pattern.compile("^/topic/notifications\\.([^/]+)$");

    private final JwtTokenProvider tokenProvider;
    private final TokenRevocationService tokenRevocationService;
    private final UserRepository userRepository;
    private final ChatMemberRepository chatMemberRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ItineraryMemberRepository itineraryMemberRepository;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == StompCommand.CONNECT) {
            authenticateConnect(accessor);
            return message;
        }
        if (command == StompCommand.SUBSCRIBE) {
            requireLiveToken(accessor);
            authorizeSubscribe(accessor);
            return message;
        }
        if (command == StompCommand.SEND) {
            requireLiveToken(accessor);
            authorizeSend(accessor);
            return message;
        }
        return message;
    }

    private void authenticateConnect(StompHeaderAccessor accessor) {
        String token = extractBearer(accessor);
        if (!StringUtils.hasText(token) || !tokenProvider.validateToken(token) || tokenRevocationService.isRevoked(token)) {
            throw new AccessDeniedException("WebSocket CONNECT requires a valid Bearer token");
        }
        String email = tokenProvider.getEmailFromToken(token);
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new AccessDeniedException("Unknown user"));
        if (Boolean.TRUE.equals(user.getIsLocked()) || "LOCKED".equalsIgnoreCase(user.getStatus())) {
            throw new AccessDeniedException("Account locked");
        }
        if (user.getTokenInvalidBefore() != null) {
            java.util.Date issuedAt = tokenProvider.getIssuedAt(token);
            if (issuedAt != null && issuedAt.toInstant().isBefore(user.getTokenInvalidBefore().atZone(ZoneId.systemDefault()).toInstant())) {
                throw new AccessDeniedException("Token revoked");
            }
        }
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        authentication.setDetails(user.getId());
        accessor.setUser(authentication);
        if (accessor.getSessionAttributes() != null) {
            accessor.getSessionAttributes().put("userId", user.getId());
            accessor.getSessionAttributes().put("email", user.getEmail());
            accessor.getSessionAttributes().put("jwt", token);
        }
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        Principal user = requireUser(accessor);
        String destination = accessor.getDestination();
        if (!StringUtils.hasText(destination) || destination.contains("*") || destination.contains("{")) {
            throw new AccessDeniedException("Subscription destination not allowed");
        }
        if ("/topic/notifications.broadcast".equals(destination) || "/topic/community".equals(destination)) {
            return;
        }
        Matcher room = ROOM_TOPIC.matcher(destination);
        if (room.matches()) {
            Long roomId = Long.valueOf(room.group(1));
            if (!canAccessRoom(roomId, userId(user, accessor), user.getName())) {
                throw new AccessDeniedException("Not a member of this room");
            }
            return;
        }
        Matcher userChatId = USER_CHAT_ID.matcher(destination);
        if (userChatId.matches()) {
            Long destUserId = Long.valueOf(userChatId.group(1));
            if (!destUserId.equals(userId(user, accessor))) {
                throw new AccessDeniedException("Cannot subscribe to another user's chat topic");
            }
            return;
        }
        Matcher userChatEmail = USER_CHAT_EMAIL.matcher(destination);
        if (userChatEmail.matches()) {
            if (!user.getName().equalsIgnoreCase(userChatEmail.group(1))) {
                throw new AccessDeniedException("Cannot subscribe to another user's chat topic");
            }
            return;
        }
        Matcher notifId = NOTIF_ID.matcher(destination);
        if (notifId.matches()) {
            if (!Long.valueOf(notifId.group(1)).equals(userId(user, accessor))) {
                throw new AccessDeniedException("Cannot subscribe to another user's notifications");
            }
            return;
        }
        Matcher notifEmail = NOTIF_EMAIL.matcher(destination);
        if (notifEmail.matches() && user.getName().equalsIgnoreCase(notifEmail.group(1))) {
            return;
        }
        throw new AccessDeniedException("Subscription destination not allowed");
    }

    private void authorizeSend(StompHeaderAccessor accessor) {
        requireUser(accessor);
        String destination = accessor.getDestination();
        if (!StringUtils.hasText(destination) || !destination.startsWith("/app/")) {
            throw new AccessDeniedException("Direct broker SEND is not allowed");
        }
        if (!destination.equals("/app/chat.sendMessage")
                && !destination.equals("/app/chat.typing")
                && !destination.equals("/app/chat.read")) {
            throw new AccessDeniedException("SEND destination not allowed");
        }
    }

    private boolean canAccessRoom(Long roomId, Long userId, String email) {
        if (userId != null && chatMemberRepository.existsByChatRoomIdAndUserId(roomId, userId)) {
            ChatRoom room = chatRoomRepository.findById(roomId).orElse(null);
            if (room != null && room.getItinerary() != null) {
                return itineraryMemberRepository.existsByItineraryIdAndUserId(room.getItinerary().getId(), userId)
                        || (room.getItinerary().getCreator() != null && room.getItinerary().getCreator().getId().equals(userId));
            }
            return true;
        }
        return false;
    }

    private Principal requireUser(StompHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (user == null || !StringUtils.hasText(user.getName()) || "anonymousUser".equals(user.getName())) {
            throw new AccessDeniedException("Unauthenticated STOMP frame");
        }
        return user;
    }

    private void requireLiveToken(StompHeaderAccessor accessor) {
        Principal user = requireUser(accessor);
        java.util.Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs == null) {
            throw new AccessDeniedException("Missing STOMP session");
        }
        Object jwtObj = attrs.get("jwt");
        if (!(jwtObj instanceof String jwt) || !StringUtils.hasText(jwt)) {
            throw new AccessDeniedException("Missing session token");
        }
        if (!tokenProvider.validateToken(jwt) || tokenRevocationService.isRevoked(jwt)) {
            throw new AccessDeniedException("Token is invalid or revoked");
        }
        User dbUser = userRepository.findByEmail(user.getName())
                .orElseThrow(() -> new AccessDeniedException("Unknown user"));
        if (Boolean.TRUE.equals(dbUser.getIsLocked()) || "LOCKED".equalsIgnoreCase(dbUser.getStatus())) {
            throw new AccessDeniedException("Account locked");
        }
        if (dbUser.getTokenInvalidBefore() != null) {
            java.util.Date issuedAt = tokenProvider.getIssuedAt(jwt);
            if (issuedAt != null && issuedAt.toInstant().isBefore(dbUser.getTokenInvalidBefore().atZone(ZoneId.systemDefault()).toInstant())) {
                throw new AccessDeniedException("Token revoked");
            }
        }
    }

    private Long userId(Principal user, StompHeaderAccessor accessor) {
        if (user instanceof UsernamePasswordAuthenticationToken token && token.getDetails() instanceof Long id) {
            return id;
        }
        Object sessionUserId = accessor.getSessionAttributes() != null ? accessor.getSessionAttributes().get("userId") : null;
        if (sessionUserId instanceof Long id) {
            return id;
        }
        return userRepository.findByEmail(user.getName()).map(User::getId).orElse(null);
    }

    private String extractBearer(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (!StringUtils.hasText(header)) {
            header = accessor.getFirstNativeHeader("authorization");
        }
        if (StringUtils.hasText(header) && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        String tokenHeader = accessor.getFirstNativeHeader("token");
        return StringUtils.hasText(tokenHeader) ? tokenHeader.trim() : null;
    }
}
