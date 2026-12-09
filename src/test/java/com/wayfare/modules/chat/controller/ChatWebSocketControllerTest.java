package com.wayfare.modules.chat.controller;

import com.wayfare.entity.User;
import com.wayfare.modules.chat.dto.ChatMessageDto;
import com.wayfare.modules.chat.dto.SendMessageRequest;
import com.wayfare.modules.chat.service.ChatService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.security.Principal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatWebSocketControllerTest {

    @Mock ChatService chatService;
    @Mock SimpMessagingTemplate messagingTemplate;
    @InjectMocks ChatWebSocketController controller;

    @Test
    void sendMessageUsesPrincipalNotPayloadEmail() {
        User real = User.builder().id(1L).email("real@example.invalid").build();
        when(chatService.resolveUser("real@example.invalid")).thenReturn(real);
        when(chatService.sendMessage(eq(8L), eq(real), any())).thenReturn(ChatMessageDto.builder().id(3L).build());

        ChatWebSocketController.WebSocketMessagePayload payload = new ChatWebSocketController.WebSocketMessagePayload();
        payload.setRoomId(8L);
        payload.setContent("hello");
        payload.setEmail("victim@example.invalid");
        payload.setClientMessageId("c-1");

        Principal principal = new UsernamePasswordAuthenticationToken("real@example.invalid", null, List.of());
        controller.handleIncomingMessage(payload, principal);

        verify(chatService, never()).resolveUser("victim@example.invalid");
        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(chatService).sendMessage(eq(8L), eq(real), captor.capture());
        assertEquals("c-1", captor.getValue().getClientMessageId());
    }

    @Test
    void sendWithoutPrincipalIsIgnored() {
        ChatWebSocketController.WebSocketMessagePayload payload = new ChatWebSocketController.WebSocketMessagePayload();
        payload.setRoomId(8L);
        payload.setContent("hello");
        payload.setEmail("victim@example.invalid");
        controller.handleIncomingMessage(payload, null);
        verifyNoInteractions(chatService);
    }

    @Test
    void typingOverwritesSpoofedIdentityFromPrincipalUser() {
        User real = User.builder().id(1L).email("real@example.invalid").fullName("Real User").build();
        when(chatService.resolveUser("real@example.invalid")).thenReturn(real);
        when(chatService.isActiveRoomMember(8L, real)).thenReturn(true);

        ChatWebSocketController.TypingPayload payload = new ChatWebSocketController.TypingPayload();
        payload.setRoomId(8L);
        payload.setUserId(99L);
        payload.setEmail("victim@example.invalid");
        payload.setUserName("Victim");
        payload.setIsTyping(true);

        Principal principal = new UsernamePasswordAuthenticationToken("real@example.invalid", null, List.of());
        controller.handleTyping(payload, principal);

        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/room.8/typing"), body.capture());
        ChatWebSocketController.TypingPayload sent = (ChatWebSocketController.TypingPayload) body.getValue();
        assertEquals(1L, sent.getUserId());
        assertEquals("real@example.invalid", sent.getEmail());
        assertEquals("Real User", sent.getUserName());
    }

    @Test
    void outsiderTypingIsNotBroadcast() {
        User outsider = User.builder().id(2L).email("out@example.invalid").fullName("Out").build();
        when(chatService.resolveUser("out@example.invalid")).thenReturn(outsider);
        when(chatService.isActiveRoomMember(8L, outsider)).thenReturn(false);

        ChatWebSocketController.TypingPayload payload = new ChatWebSocketController.TypingPayload();
        payload.setRoomId(8L);
        payload.setEmail("out@example.invalid");
        payload.setIsTyping(true);

        controller.handleTyping(payload, new UsernamePasswordAuthenticationToken("out@example.invalid", null, List.of()));

        verify(messagingTemplate, never()).convertAndSend(anyString(), any(Object.class));
    }
}
