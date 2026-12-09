package com.wayfare.modules.chat.controller;

import com.wayfare.entity.User;
import com.wayfare.modules.chat.dto.ChatMessageDto;
import com.wayfare.modules.chat.dto.SendMessageRequest;
import com.wayfare.modules.chat.service.ChatService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
@Slf4j
public class ChatWebSocketController {

    private final ChatService chatService;
    private final SimpMessagingTemplate messagingTemplate;

    @Data
    public static class WebSocketMessagePayload {
        private Long roomId;
        private String content;
        private String messageType; // TEXT, IMAGE, VIDEO, LOCATION
        private String email;
        private String clientMessageId;
    }

    @Data
    public static class TypingPayload {
        private Long roomId;
        private Long userId;
        private String email;
        private String userName;
        private Boolean isTyping;
    }

    @Data
    public static class ReadReceiptPayload {
        private Long roomId;
        private Long userId;
        private String email;
        private String userName;
        private Long lastReadMessageId;
    }

    @MessageMapping("/chat.sendMessage")
    public void handleIncomingMessage(@Payload WebSocketMessagePayload payload, java.security.Principal principal) {
        if (payload == null || payload.getRoomId() == null || payload.getContent() == null || payload.getContent().isBlank()) {
            log.warn("Invalid WebSocket message payload received");
            return;
        }
        if (principal == null || principal.getName() == null || principal.getName().isBlank()) {
            log.warn("Rejecting WebSocket message: authenticated principal required");
            return;
        }

        String email = principal.getName().trim();
        User user;
        try {
            user = chatService.resolveUser(email);
        } catch (Exception e) {
            log.warn("WebSocket message sender not found for principal {}: {}", email, e.getMessage());
            return;
        }

        SendMessageRequest request = SendMessageRequest.builder()
                .content(payload.getContent())
                .messageType(payload.getMessageType() != null ? payload.getMessageType() : "TEXT")
                .clientMessageId(payload.getClientMessageId())
                .build();

        ChatMessageDto sent = chatService.sendMessage(payload.getRoomId(), user, request);
        log.info("WebSocket message processed and broadcasted with ID: {}", sent.getId());
    }

    @MessageMapping("/chat.typing")
    public void handleTyping(@Payload TypingPayload payload, java.security.Principal principal) {
        if (payload == null || payload.getRoomId() == null || principal == null || principal.getName() == null) {
            return;
        }
        User user;
        try {
            user = chatService.resolveUser(principal.getName().trim());
        } catch (Exception e) {
            log.warn("Typing sender not found: {}", e.getMessage());
            return;
        }
        if (!chatService.isActiveRoomMember(payload.getRoomId(), user)) {
            return;
        }
        payload.setUserId(user.getId());
        payload.setEmail(user.getEmail());
        payload.setUserName(user.getFullName());
        messagingTemplate.convertAndSend("/topic/room." + payload.getRoomId() + "/typing", payload);
    }

    @MessageMapping("/chat.read")
    public void handleReadReceipt(@Payload ReadReceiptPayload payload, java.security.Principal principal) {
        if (payload == null || payload.getRoomId() == null || principal == null) {
            return;
        }
        try {
            User user = chatService.resolveUser(principal.getName().trim());
            chatService.markRoomAsRead(payload.getRoomId(), user);
        } catch (Exception e) {
            log.warn("Failed to process WebSocket read receipt: {}", e.getMessage());
        }
    }
}
