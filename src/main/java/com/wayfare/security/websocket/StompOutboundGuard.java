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
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.time.ZoneId;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
@Slf4j
public class StompOutboundGuard implements ChannelInterceptor {

    private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/room\\.(\\d+)");

    private final UserRepository userRepository;
    private final ChatMemberRepository chatMemberRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ItineraryMemberRepository itineraryMemberRepository;
    private final TokenRevocationService tokenRevocationService;
    private final JwtTokenProvider tokenProvider;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        Principal user = accessor.getUser();
        if (user == null) {
            return message;
        }
        Map<String, Object> attrs = accessor.getSessionAttributes();
        String jwt = attrs != null && attrs.get("jwt") instanceof String s ? s : null;
        if (attrs == null || jwt == null || jwt.isBlank()) {
            return null;
        }
        User dbUser = userRepository.findByEmail(user.getName()).orElse(null);
        if (dbUser == null
                || Boolean.TRUE.equals(dbUser.getIsLocked())
                || "LOCKED".equalsIgnoreCase(dbUser.getStatus())
                || tokenRevocationService.isRevoked(jwt)
                || sessionInvalidated(dbUser, jwt)) {
            return null;
        }
        String dest = accessor.getDestination();
        if (dest == null) {
            return message;
        }
        Matcher room = ROOM_TOPIC.matcher(dest);
        if (room.find()) {
            Long roomId = Long.valueOf(room.group(1));
            if (!chatMemberRepository.existsByChatRoomIdAndUserId(roomId, dbUser.getId())) {
                return null;
            }
            ChatRoom chatRoom = chatRoomRepository.findById(roomId).orElse(null);
            if (chatRoom != null && chatRoom.getItinerary() != null) {
                Long itineraryId = chatRoom.getItinerary().getId();
                boolean stillMember = itineraryMemberRepository.existsByItineraryIdAndUserId(itineraryId, dbUser.getId())
                        || (chatRoom.getItinerary().getCreator() != null
                        && chatRoom.getItinerary().getCreator().getId().equals(dbUser.getId()));
                if (!stillMember) {
                    return null;
                }
            }
        }
        return message;
    }

    private boolean sessionInvalidated(User dbUser, String jwt) {
        if (dbUser.getTokenInvalidBefore() == null || jwt == null || !tokenProvider.validateToken(jwt)) {
            return dbUser.getTokenInvalidBefore() != null && jwt != null;
        }
        java.util.Date issuedAt = tokenProvider.getIssuedAt(jwt);
        return issuedAt != null && issuedAt.toInstant()
                .isBefore(dbUser.getTokenInvalidBefore().atZone(ZoneId.systemDefault()).toInstant());
    }
}
