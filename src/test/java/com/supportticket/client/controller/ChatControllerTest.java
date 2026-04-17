package com.supportticket.client.controller;

import com.supportticket.client.model.ChatMessage;
import com.supportticket.client.model.ElicitationResponse;
import com.supportticket.client.model.ServerMessage;
import com.supportticket.client.service.ChatService;
import com.supportticket.client.service.ElicitationHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ChatController}.
 *
 * No Spring context is loaded; dependencies are injected as Mockito mocks.
 * Tests focus on routing logic and guard conditions (blank messages, stale
 * elicitation responses) without caring about downstream processing details.
 */
@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    @Mock private ChatService chatService;
    @Mock private ElicitationHandler elicitationHandler;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private SimpMessageHeaderAccessor accessor;

    private ChatController controller;

    @BeforeEach
    void setUp() {
        controller = new ChatController(chatService, elicitationHandler, messagingTemplate);
        // lenient: handleElicitationResponse does not call getSessionId()
        lenient().when(accessor.getSessionId()).thenReturn("test-session-id");
    }

    // ── handleChat ────────────────────────────────────────────────────────────

    @Test
    void handleChat_delegatesToChatService_withSessionIdAndContent() {
        ChatMessage msg = new ChatMessage("Create a ticket for Acme Corp");

        controller.handleChat(msg, accessor);

        verify(chatService).processMessage("test-session-id", "Create a ticket for Acme Corp");
    }

    @Test
    void handleChat_ignoresBlankContent() {
        controller.handleChat(new ChatMessage("   "), accessor);

        verifyNoInteractions(chatService);
    }

    @Test
    void handleChat_ignoresNullContent() {
        controller.handleChat(new ChatMessage(null), accessor);

        verifyNoInteractions(chatService);
    }

    @Test
    void handleChat_ignoresEmptyString() {
        controller.handleChat(new ChatMessage(""), accessor);

        verifyNoInteractions(chatService);
    }

    @Test
    void handleChat_doesNotInteractWithElicitationHandler() {
        controller.handleChat(new ChatMessage("hello"), accessor);

        verifyNoInteractions(elicitationHandler);
    }

    // ── handleElicitationResponse ─────────────────────────────────────────────

    @Test
    void handleElicitationResponse_completesElicitation_whenPending() {
        when(elicitationHandler.isPending()).thenReturn(true);
        ElicitationResponse response = new ElicitationResponse("id-001", "Joe Smith");

        controller.handleElicitationResponse(response, accessor);

        verify(elicitationHandler).complete(response);
    }

    @Test
    void handleElicitationResponse_sendsErrorMessage_whenNoPendingElicitation() {
        when(elicitationHandler.isPending()).thenReturn(false);

        controller.handleElicitationResponse(new ElicitationResponse("id", "name"), accessor);

        verify(elicitationHandler, never()).complete(any());

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/chat"), captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("ERROR");
        assertThat(captor.getValue().getContent()).contains("No pending elicitation");
    }

    @Test
    void handleElicitationResponse_doesNotCallChatService() {
        when(elicitationHandler.isPending()).thenReturn(true);

        controller.handleElicitationResponse(new ElicitationResponse("id", "name"), accessor);

        verifyNoInteractions(chatService);
    }

    @Test
    void handleElicitationResponse_passesExactResponseToHandler() {
        when(elicitationHandler.isPending()).thenReturn(true);
        ElicitationResponse response = new ElicitationResponse("guid-xyz", "Alice Wonder");

        controller.handleElicitationResponse(response, accessor);

        ArgumentCaptor<ElicitationResponse> captor =
                ArgumentCaptor.forClass(ElicitationResponse.class);
        verify(elicitationHandler).complete(captor.capture());
        assertThat(captor.getValue().getSelectedId()).isEqualTo("guid-xyz");
        assertThat(captor.getValue().getSelectedName()).isEqualTo("Alice Wonder");
    }

    // ── handleNewChat ─────────────────────────────────────────────────────────

    @Test
    void handleNewChat_clearsHistoryForCurrentSession() {
        controller.handleNewChat(accessor);

        verify(chatService).clearHistory("test-session-id");
    }

    @Test
    void handleNewChat_sendsASSISTANTConfirmation() {
        controller.handleNewChat(accessor);

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/chat"), captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("ASSISTANT");
        assertThat(captor.getValue().getContent()).contains("Chat history cleared");
    }

    @Test
    void handleNewChat_doesNotInteractWithElicitationHandler() {
        controller.handleNewChat(accessor);

        verifyNoInteractions(elicitationHandler);
    }

    @Test
    void handleNewChat_usesCorrectTopicDestination() {
        controller.handleNewChat(accessor);

        verify(messagingTemplate).convertAndSend(
                eq("/topic/chat"),
                any(ServerMessage.class));
    }
}
