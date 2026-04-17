package com.supportticket.client.service;

import com.supportticket.client.model.ServerMessage;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Orchestrates conversation between the browser and OpenAI + MCP tools.
 *
 * Each WebSocket session gets its own conversation slot (keyed by sessionId).
 * {@link MessageChatMemoryAdvisor} is built per-request with the sessionId as
 * conversationId so history is correctly scoped.
 *
 * When OpenAI calls lookupAssignee and the MCP server triggers elicitation,
 * {@link ElicitationHandler} blocks this async thread and waits for the user
 * to pick a candidate via WebSocket — then unblocks transparently.
 */
@Service
public class ChatService {

    static final String SYSTEM_PROMPT = """
            You are a helpful IT support ticket assistant.

            When the user wants to create a support ticket, follow these steps in order:
            1. Identify the assignee name, company name, issue description, and requester name
               from the conversation. If the requester name is not given, use "IT Support User".
            2. Call lookupAssignee with the assignee's name. If the tool triggers elicitation
               (multiple matches found), the user will be asked to choose — you will receive the
               confirmed Assignee automatically; do not ask the user again.
            3. Call lookupPriority with the company name to get the numeric priority.
            4. Call createTicket with all six required fields:
               requestorName, ticketDescription, companyName, priority,
               assigneeName (from step 2), assigneeEmail (from step 2).
            5. Confirm success to the user and include key ticket details.

            If any required information is missing, ask the user for it before proceeding.
            Keep your replies concise and friendly.
            """;

    private final ChatClient chatClient;
    private final SimpMessagingTemplate messagingTemplate;

    // Shared memory repository — per-session history keyed by sessionId
    private final ChatMemory chatMemory = MessageWindowChatMemory.builder()
            .chatMemoryRepository(new InMemoryChatMemoryRepository())
            .maxMessages(20)
            .build();

    public ChatService(ChatClient chatClient, SimpMessagingTemplate messagingTemplate) {
        this.chatClient = chatClient;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Processes a user message asynchronously so the WebSocket handler thread
     * is not blocked (tool calls + elicitation can take seconds/minutes).
     */
    @Async("chatTaskExecutor")
    public void processMessage(String sessionId, String userMessage) {
        try {
            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("THINKING", "Processing your request…"));

            MessageChatMemoryAdvisor memoryAdvisor = MessageChatMemoryAdvisor
                    .builder(chatMemory)
                    .conversationId(sessionId)
                    .build();

            String response = chatClient.prompt()
                    .system(SYSTEM_PROMPT)
                    .user(userMessage)
                    .advisors(memoryAdvisor)
                    .call()
                    .content();

            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("ASSISTANT", response));

        } catch (Exception e) {
            String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("ERROR", "Sorry, something went wrong: " + errorMsg));
        }
    }

    /**
     * Clears conversation history for a session (triggered by "New Chat").
     */
    public void clearHistory(String sessionId) {
        chatMemory.clear(sessionId);
    }
}
