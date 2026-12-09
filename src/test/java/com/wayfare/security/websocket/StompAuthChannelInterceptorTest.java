package com.wayfare.security.websocket;

import com.wayfare.entity.User;
import com.wayfare.repository.ChatMemberRepository;
import com.wayfare.repository.ChatRoomRepository;
import com.wayfare.repository.ItineraryMemberRepository;
import com.wayfare.repository.UserRepository;
import com.wayfare.security.JwtTokenProvider;
import com.wayfare.security.TokenRevocationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.security.Principal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StompAuthChannelInterceptorTest {

    @Mock JwtTokenProvider tokenProvider;
    @Mock TokenRevocationService tokenRevocationService;
    @Mock UserRepository userRepository;
    @Mock ChatMemberRepository chatMemberRepository;
    @Mock ChatRoomRepository chatRoomRepository;
    @Mock ItineraryMemberRepository itineraryMemberRepository;

    StompAuthChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new StompAuthChannelInterceptor(
                tokenProvider, tokenRevocationService, userRepository,
                chatMemberRepository, chatRoomRepository, itineraryMemberRepository);
    }

    @Test
    void connectWithoutBearerIsRejected() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void connectSetsPrincipalFromVerifiedJwtNotPayloadEmail() {
        when(tokenProvider.validateToken("good")).thenReturn(true);
        when(tokenRevocationService.isRevoked("good")).thenReturn(false);
        when(tokenProvider.getEmailFromToken("good")).thenReturn("real@example.invalid");
        User user = User.builder().id(11L).email("real@example.invalid").isLocked(false).status("ACTIVE").build();
        when(userRepository.findByEmail("real@example.invalid")).thenReturn(Optional.of(user));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer good");
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        Message<?> result = interceptor.preSend(message, null);
        assertNotNull(result);
        StompHeaderAccessor out = StompHeaderAccessor.wrap(result);
        assertEquals("real@example.invalid", out.getUser().getName());
    }

    @Test
    void subscribeToForeignUserTopicIsRejected() {
        stubLiveSession("jwt-me", "me@example.invalid", liveUser(1L, "me@example.invalid"));
        Message<byte[]> message = subscribeMessage("/topic/user.99.chat", principal("me@example.invalid", 1L), "jwt-me");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void subscribeWildcardIsRejected() {
        stubLiveSession("jwt-me", "me@example.invalid", liveUser(1L, "me@example.invalid"));
        Message<byte[]> message = subscribeMessage("/topic/room.*", principal("me@example.invalid", 1L), "jwt-me");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void sendDirectlyToBrokerIsRejected() {
        stubLiveSession("jwt-me", "me@example.invalid", liveUser(1L, "me@example.invalid"));
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/topic/room.5");
        accessor.setUser(principal("me@example.invalid", 1L));
        accessor.setSessionAttributes(session("jwt-me"));
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void subscribeOwnRoomWhenMemberIsAllowed() {
        stubLiveSession("jwt-me", "me@example.invalid", liveUser(1L, "me@example.invalid"));
        when(chatMemberRepository.existsByChatRoomIdAndUserId(5L, 1L)).thenReturn(true);
        Message<byte[]> message = subscribeMessage("/topic/room.5", principal("me@example.invalid", 1L), "jwt-me");
        assertNotNull(interceptor.preSend(message, null));
    }

    @Test
    void subscribeFailsClosedWhenJwtMissingFromSession() {
        Message<byte[]> message = subscribeMessage("/topic/room.5", principal("me@example.invalid", 1L), null);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
        verifyNoInteractions(chatMemberRepository);
    }

    @Test
    void subscribeAfterLogoutRevocationIsRejected() {
        when(tokenProvider.validateToken("revoked")).thenReturn(true);
        when(tokenRevocationService.isRevoked("revoked")).thenReturn(true);
        Message<byte[]> message = subscribeMessage("/topic/room.5", principal("me@example.invalid", 1L), "revoked");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void sendAfterAccountLockIsRejected() {
        User locked = liveUser(1L, "me@example.invalid");
        locked.setIsLocked(true);
        locked.setStatus("LOCKED");
        stubLiveSession("jwt-me", "me@example.invalid", locked);
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/app/chat.typing");
        accessor.setUser(principal("me@example.invalid", 1L));
        accessor.setSessionAttributes(session("jwt-me"));
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void sendAfterPasswordResetInvalidationIsRejected() {
        User user = liveUser(1L, "me@example.invalid");
        user.setTokenInvalidBefore(LocalDateTime.now());
        stubLiveSession("jwt-old", "me@example.invalid", user);
        when(tokenProvider.getIssuedAt("jwt-old")).thenReturn(java.sql.Timestamp.valueOf(LocalDateTime.now().minusDays(1)));
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/app/chat.sendMessage");
        accessor.setUser(principal("me@example.invalid", 1L));
        accessor.setSessionAttributes(session("jwt-old"));
        accessor.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    @Test
    void subscribeAfterTokenExpiryIsRejected() {
        when(tokenProvider.validateToken("expired")).thenReturn(false);
        Message<byte[]> message = subscribeMessage("/topic/room.5", principal("me@example.invalid", 1L), "expired");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> interceptor.preSend(message, null));
    }

    private Message<byte[]> subscribeMessage(String destination, Principal user, String jwt) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setUser(user);
        accessor.setSessionAttributes(session(jwt));
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Map<String, Object> session(String jwt) {
        Map<String, Object> attrs = new HashMap<>();
        if (jwt != null) {
            attrs.put("jwt", jwt);
        }
        return attrs;
    }

    private User liveUser(Long id, String email) {
        return User.builder().id(id).email(email).isLocked(false).status("ACTIVE").fullName("Me").build();
    }

    private void stubLiveSession(String jwt, String email, User user) {
        when(tokenProvider.validateToken(jwt)).thenReturn(true);
        when(tokenRevocationService.isRevoked(jwt)).thenReturn(false);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
    }

    private Principal principal(String email, Long userId) {
        UsernamePasswordAuthenticationToken token = new UsernamePasswordAuthenticationToken(email, null, List.of());
        token.setDetails(userId);
        return token;
    }
}
