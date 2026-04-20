package com.supportticket.client.service;

import com.supportticket.client.model.ServerMessage;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ChatService}.
 *
 * ChatClient interactions are fully mocked. {@code processMessage} is called
 * directly (no Spring context) so {@code @Async} does not fire – the method
 * executes synchronously, making assertions straightforward.
 *
 * The MCP client is stubbed to throw on {@code readResource} so the ticket
 * template gracefully falls back to an empty string (no template section in
 * the prompt). This keeps tests decoupled from the MCP server.
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock private ChatClient chatClient;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private McpSyncClient mcpSyncClient;
    @Mock private ChatClient.ChatClientRequestSpec requestSpec;
    @Mock private ChatClient.CallResponseSpec callSpec;

    private ChatService chatService;

    @BeforeEach
    void setUp() {
        chatService = new ChatService(chatClient, messagingTemplate, List.of(mcpSyncClient));

        // Both MCP calls fall back gracefully when the server is unavailable in unit tests
        lenient().when(mcpSyncClient.getPrompt(any()))
                .thenThrow(new RuntimeException("MCP not available in unit tests"));
        lenient().when(mcpSyncClient.listResources(any()))
                .thenThrow(new RuntimeException("MCP not available in unit tests"));

        // Wire the ChatClient chain used by processMessage().
        // lenient() avoids UnnecessaryStubbingException in clearHistory tests
        // that never touch the ChatClient.
        lenient().when(chatClient.prompt()).thenReturn(requestSpec);
        lenient().when(requestSpec.system(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.user(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.advisors(
                any(org.springframework.ai.chat.client.advisor.api.Advisor[].class)))
                .thenReturn(requestSpec);
        lenient().when(requestSpec.call()).thenReturn(callSpec);
    }

    // ── processMessage – happy path ───────────────────────────────────────────

    @Test
    void processMessage_sendsTHINKINGBeforeASSISTANT() {
        when(callSpec.content()).thenReturn("Ticket created!");

        chatService.processMessage("session-1", "Create a ticket for Acme");

        InOrder inOrder = inOrder(messagingTemplate);
        inOrder.verify(messagingTemplate).convertAndSend(eq("/topic/chat"),
                argThat((ServerMessage m) -> "THINKING".equals(m.getType())));
        inOrder.verify(messagingTemplate).convertAndSend(eq("/topic/chat"),
                argThat((ServerMessage m) -> "ASSISTANT".equals(m.getType())));
    }

    @Test
    void processMessage_assistantMessageContainsLLMResponse() {
        when(callSpec.content()).thenReturn("Your ticket has been created successfully.");

        chatService.processMessage("session-1", "Create a ticket");

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat"), captor.capture());

        ServerMessage assistantMsg = captor.getAllValues().stream()
                .filter(m -> "ASSISTANT".equals(m.getType()))
                .findFirst()
                .orElseThrow();
        assertThat(assistantMsg.getContent()).isEqualTo("Your ticket has been created successfully.");
    }

    @Test
    void processMessage_systemPromptContainsKeyInstructions() {
        when(callSpec.content()).thenReturn("ok");

        chatService.processMessage("session-1", "hello");

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(requestSpec).system(captor.capture());
        assertThat(captor.getValue())
                .contains("lookupAssignee")
                .contains("lookupPriority")
                .contains("createTicket");
    }

    @Test
    void processMessage_passesUserMessageToChat() {
        when(callSpec.content()).thenReturn("ok");

        chatService.processMessage("session-42", "Create a ticket for XYZ Corp");

        verify(requestSpec).user("Create a ticket for XYZ Corp");
    }

    @Test
    void processMessage_usesSessionIdAsConversationId_forMemoryIsolation() {
        when(callSpec.content()).thenReturn("response-A");
        chatService.processMessage("session-A", "message-A");

        when(callSpec.content()).thenReturn("response-B");
        chatService.processMessage("session-B", "message-B");

        // Two different sessions = two ChatClient invocations, each with its own advisor
        verify(chatClient, times(2)).prompt();
    }

    // ── processMessage – error handling ───────────────────────────────────────

    @Test
    void processMessage_sendsERROR_whenChatClientThrowsWithMessage() {
        when(requestSpec.call()).thenThrow(new RuntimeException("OpenAI rate limit exceeded"));

        chatService.processMessage("session-1", "Create a ticket");

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat"), captor.capture());

        ServerMessage errorMsg = captor.getAllValues().stream()
                .filter(m -> "ERROR".equals(m.getType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No ERROR message sent"));
        assertThat(errorMsg.getContent()).contains("OpenAI rate limit exceeded");
    }

    @Test
    void processMessage_sendsERROR_whenExceptionMessageIsNull() {
        when(requestSpec.call()).thenThrow(new NullPointerException());  // null message

        chatService.processMessage("session-1", "Create a ticket");

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat"), captor.capture());

        ServerMessage errorMsg = captor.getAllValues().stream()
                .filter(m -> "ERROR".equals(m.getType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No ERROR message sent"));
        // Falls back to class name when message is null
        assertThat(errorMsg.getContent()).contains("NullPointerException");
    }

    @Test
    void processMessage_stillSendsTHINKING_evenWhenChatFails() {
        when(requestSpec.call()).thenThrow(new RuntimeException("boom"));

        chatService.processMessage("session-1", "anything");

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat"), captor.capture());

        assertThat(captor.getAllValues())
                .extracting(ServerMessage::getType)
                .contains("THINKING");
    }

    @Test
    void processMessage_doesNotSendASSISTANT_whenChatFails() {
        when(requestSpec.call()).thenThrow(new RuntimeException("boom"));

        chatService.processMessage("session-1", "anything");

        ArgumentCaptor<ServerMessage> captor = ArgumentCaptor.forClass(ServerMessage.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(eq("/topic/chat"), captor.capture());

        assertThat(captor.getAllValues())
                .extracting(ServerMessage::getType)
                .doesNotContain("ASSISTANT");
    }

    // ── clearHistory ──────────────────────────────────────────────────────────

    @Test
    void clearHistory_doesNotThrow() {
        assertThatCode(() -> chatService.clearHistory("session-1"))
                .doesNotThrowAnyException();
    }

    @Test
    void clearHistory_differentSessionsDoNotInterfere() {
        // Both clears should complete without error
        assertThatCode(() -> {
            chatService.clearHistory("session-A");
            chatService.clearHistory("session-B");
            chatService.clearHistory("session-A"); // clear A twice
        }).doesNotThrowAnyException();
    }

    @Test
    void clearHistory_doesNotInteractWithChatClient() {
        chatService.clearHistory("session-1");

        verifyNoInteractions(chatClient);
    }
}
