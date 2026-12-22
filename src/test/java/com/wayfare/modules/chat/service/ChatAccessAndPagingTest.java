package com.wayfare.modules.chat.service;

import com.wayfare.entity.ChatMember;
import com.wayfare.entity.ChatMessage;
import com.wayfare.entity.ChatRoom;
import com.wayfare.entity.Itinerary;
import com.wayfare.entity.User;
import com.wayfare.modules.chat.dto.ChatMessageDto;
import com.wayfare.modules.chat.dto.ChatRoomDto;
import com.wayfare.modules.chat.dto.SendMessageRequest;
import com.wayfare.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatAccessAndPagingTest {
    @Mock ChatRoomRepository chatRoomRepository;
    @Mock ChatMessageRepository chatMessageRepository;
    @Mock ChatMemberRepository chatMemberRepository;
    @Mock UserRepository userRepository;
    @Mock ItineraryRepository itineraryRepository;
    @Mock ItineraryMemberRepository itineraryMemberRepository;
    @Mock SimpMessagingTemplate messagingTemplate;
    @InjectMocks ChatService chatService;

    private User user(long id, String email) {
        return User.builder().id(id).email(email).fullName("User " + id).lastLoginAt(LocalDateTime.now()).build();
    }

    @Test
    void outsiderCannotJoinPrivateItineraryRoom() {
        User owner = user(1, "owner@example.invalid");
        User outsider = user(2, "out@example.invalid");
        Itinerary itinerary = Itinerary.builder().id(40L).title("Secret").creator(owner).isPublic(false).build();
        when(itineraryRepository.findById(40L)).thenReturn(Optional.of(itinerary));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(40L, 2L)).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> chatService.getOrCreateItineraryRoom(40L, outsider));
        verify(chatMemberRepository, never()).save(any());
    }

    @Test
    void itineraryOwnerGetsOwnerRoleWhenCreatingRoom() {
        User owner = user(1, "owner@example.invalid");
        User companion = user(2, "friend@example.invalid");
        Itinerary itinerary = Itinerary.builder().id(41L).title("Trip").creator(owner).isPublic(false).build();
        when(itineraryRepository.findById(41L)).thenReturn(Optional.of(itinerary));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(41L, 1L)).thenReturn(true);
        when(itineraryMemberRepository.findByItineraryId(41L)).thenReturn(List.of(
                com.wayfare.entity.ItineraryMember.builder().id(10L).itinerary(itinerary).user(companion).role("EDITOR").build()
        ));
        when(chatRoomRepository.findByItineraryId(41L)).thenReturn(Optional.empty());
        when(chatRoomRepository.save(any())).thenAnswer(inv -> {
            ChatRoom room = inv.getArgument(0);
            room.setId(70L);
            return room;
        });
        when(chatMemberRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(chatMessageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(chatMemberRepository.findByChatRoomId(70L)).thenReturn(List.of());
        when(chatMessageRepository.findTop1ByChatRoomIdOrderByCreatedAtDesc(70L)).thenReturn(Optional.empty());

        ChatRoomDto dto = chatService.getOrCreateItineraryRoom(41L, owner);
        assertNotNull(dto);
        org.mockito.ArgumentCaptor<ChatMember> captor = org.mockito.ArgumentCaptor.forClass(ChatMember.class);
        verify(chatMemberRepository, atLeastOnce()).save(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(m -> "OWNER".equals(m.getRole()) && m.getUser().getId().equals(1L)));
    }

    @Test
    void itineraryRoomRequiresAtLeastTwoMembers() {
        User owner = user(1, "owner@example.invalid");
        Itinerary itinerary = Itinerary.builder().id(43L).title("Solo Trip").creator(owner).isPublic(false).build();
        when(itineraryRepository.findById(43L)).thenReturn(Optional.of(itinerary));
        when(itineraryMemberRepository.findByItineraryId(43L)).thenReturn(List.of());

        assertThrows(IllegalArgumentException.class, () -> chatService.getOrCreateItineraryRoom(43L, owner));
        verify(chatRoomRepository, never()).save(any());
    }

    @Test
    void removedItineraryMemberCannotReadRoomHistory() {
        User removed = user(3, "gone@example.invalid");
        Itinerary itinerary = Itinerary.builder().id(42L).title("Trip").creator(user(1, "o@example.invalid")).build();
        ChatRoom room = ChatRoom.builder().id(80L).itinerary(itinerary).type("GROUP").build();
        when(chatRoomRepository.findById(80L)).thenReturn(Optional.of(room));
        when(chatMemberRepository.findByChatRoomIdAndUserId(80L, 3L))
                .thenReturn(Optional.of(ChatMember.builder().id(9L).chatRoom(room).user(removed).role("MEMBER").build()));
        when(itineraryMemberRepository.existsByItineraryIdAndUserId(42L, 3L)).thenReturn(false);

        assertThrows(AccessDeniedException.class, () -> chatService.getRoomMessages(80L, removed, null, null));
        verify(chatMessageRepository, never()).findByChatRoomIdOrderByCreatedAtAsc(any());
    }

    @Test
    void getRoomMessagesDoesNotMarkRead() {
        User member = user(1, "me@example.invalid");
        ChatRoom room = ChatRoom.builder().id(81L).type("DIRECT").build();
        ChatMember chatMember = ChatMember.builder().id(1L).chatRoom(room).user(member).lastReadMessageId(1L).build();
        ChatMessage msg = ChatMessage.builder().id(5L).chatRoom(room).sender(member).content("hi").createdAt(LocalDateTime.now()).build();
        when(chatRoomRepository.findById(81L)).thenReturn(Optional.of(room));
        when(chatMemberRepository.findByChatRoomIdAndUserId(81L, 1L)).thenReturn(Optional.of(chatMember));
        when(chatMessageRepository.findByChatRoomIdOrderByCreatedAtAsc(81L)).thenReturn(List.of(msg));
        when(chatMemberRepository.findByChatRoomId(81L)).thenReturn(List.of(chatMember));

        List<ChatMessageDto> result = chatService.getRoomMessages(81L, member, null, null);
        assertEquals(1, result.size());
        verify(chatMemberRepository, never()).save(any());
    }

    @Test
    void getRoomMessagesUsesBoundedPageWhenRequested() {
        User member = user(1, "me@example.invalid");
        ChatRoom room = ChatRoom.builder().id(82L).type("DIRECT").build();
        ChatMember chatMember = ChatMember.builder().id(1L).chatRoom(room).user(member).build();
        ChatMessage older = ChatMessage.builder().id(1L).chatRoom(room).sender(member).content("old").createdAt(LocalDateTime.now().minusMinutes(2)).build();
        ChatMessage newer = ChatMessage.builder().id(2L).chatRoom(room).sender(member).content("new").createdAt(LocalDateTime.now()).build();
        when(chatRoomRepository.findById(82L)).thenReturn(Optional.of(room));
        when(chatMemberRepository.findByChatRoomIdAndUserId(82L, 1L)).thenReturn(Optional.of(chatMember));
        when(chatMessageRepository.findByChatRoomIdOrderByCreatedAtDesc(eq(82L), any())).thenReturn(List.of(newer, older));
        when(chatMemberRepository.findByChatRoomId(82L)).thenReturn(List.of(chatMember));

        List<ChatMessageDto> page = chatService.getRoomMessages(82L, member, 0, 2);
        assertEquals(2, page.size());
        assertEquals(1L, page.get(0).getId());
        assertEquals(2L, page.get(1).getId());
        verify(chatMessageRepository).findByChatRoomIdOrderByCreatedAtDesc(eq(82L), eq(PageRequest.of(0, 2)));
    }

    @Test
    void resolveUserDoesNotMutateLastLogin() {
        User stored = user(4, "chat@example.invalid");
        LocalDateTime previous = stored.getLastLoginAt();
        when(userRepository.findByEmail("chat@example.invalid")).thenReturn(Optional.of(stored));

        User loaded = chatService.resolveUser("chat@example.invalid");
        assertEquals(previous, loaded.getLastLoginAt());
        verify(userRepository, never()).save(any());
    }

    @Test
    void listingRoomsDoesNotDeleteDirectMembers() {
        User me = user(1, "me@example.invalid");
        when(userRepository.findByEmail(ChatService.AI_ASSISTANT_EMAIL)).thenReturn(Optional.of(user(99, ChatService.AI_ASSISTANT_EMAIL)));
        ChatRoom ai = ChatRoom.builder().id(1L).type("DIRECT").build();
        when(chatRoomRepository.findDirectRoomBetweenUsers(1L, 99L)).thenReturn(List.of(ai));
        ChatRoom direct = ChatRoom.builder().id(2L).type("DIRECT").creator(me).build();
        when(chatRoomRepository.findRoomsByUserId(1L)).thenReturn(List.of(ai, direct));
        ChatMember extra = ChatMember.builder().id(30L).user(user(3, "extra@example.invalid")).build();
        when(chatMemberRepository.findByChatRoomId(2L)).thenReturn(List.of(
                ChatMember.builder().id(10L).user(me).build(),
                ChatMember.builder().id(20L).user(user(2, "b@example.invalid")).build(),
                extra
        ));
        when(chatMemberRepository.findByChatRoomId(1L)).thenReturn(List.of(
                ChatMember.builder().id(1L).user(me).build(),
                ChatMember.builder().id(2L).user(user(99, ChatService.AI_ASSISTANT_EMAIL)).build()
        ));
        when(chatMessageRepository.findTop1ByChatRoomIdOrderByCreatedAtDesc(any())).thenReturn(Optional.empty());
        when(chatMessageRepository.countUnreadMessages(any(), any())).thenReturn(0L);

        chatService.getUserRooms(me);
        verify(chatMemberRepository, never()).delete(any());
    }

    @Test
    void sendMessageEchoesClientMessageIdOnRestAndWs() {
        User me = user(1, "me@example.invalid");
        ChatRoom room = ChatRoom.builder().id(90L).type("DIRECT").build();
        ChatMember member = ChatMember.builder().id(1L).chatRoom(room).user(me).build();
        when(chatRoomRepository.findById(90L)).thenReturn(Optional.of(room));
        when(chatMemberRepository.findByChatRoomIdAndUserId(90L, 1L)).thenReturn(Optional.of(member));
        when(chatMessageRepository.save(any())).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            m.setId(55L);
            m.setCreatedAt(LocalDateTime.now());
            return m;
        });

        SendMessageRequest request = SendMessageRequest.builder()
                .content("hello")
                .messageType("TEXT")
                .clientMessageId("c-echo-1")
                .build();
        ChatMessageDto dto = chatService.sendMessage(90L, me, request);
        assertEquals("c-echo-1", dto.getClientMessageId());

        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/room.90"), body.capture());
        ChatMessageDto broadcast = (ChatMessageDto) body.getValue();
        assertEquals("c-echo-1", broadcast.getClientMessageId());
        assertEquals(55L, broadcast.getId());
    }
}
