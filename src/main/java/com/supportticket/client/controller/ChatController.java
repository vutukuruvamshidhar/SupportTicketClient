package com.supportticket.client.controller;

import com.supportticket.client.model.ChatMessage;
import com.supportticket.client.model.ElicitationResponse;
import com.supportticket.client.model.ServerMessage;
import com.supportticket.client.service.ChatService;
import com.supportticket.client.service.ElicitationHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

/**
 * WebSocket (STOMP) controller.
 *
 * Inbound destinations (browser → server):
 *   /app/chat                 – user chat message
 *   /app/elicitation-response – user's assignee selection
 *   /app/new-chat             – clear conversation history
 *
 * Outbound topics (server → browser, via SimpMessagingTemplate):
 *   /topic/chat               – assistant replies (ASSISTANT | THINKING | ERROR)
 *   /topic/elicitation        – disambiguation request
 */
@Controller
public class ChatController {

    private final ChatService chatService;
    private final ElicitationHandler elicitationHandler;
    private final SimpMessagingTemplate messagingTemplate;

    public ChatController(ChatService chatService,
                          ElicitationHandler elicitationHandler,
                          SimpMessagingTemplate messagingTemplate) {
        this.chatService = chatService;
        this.elicitationHandler = elicitationHandler;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Receives a chat message from the browser and triggers async processing.
     * The response is pushed back via /topic/chat when ready.
     */
    @MessageMapping("/chat")
    public void handleChat(ChatMessage message, SimpMessageHeaderAccessor accessor) {
        String sessionId = accessor.getSessionId();

        if (message.getContent() == null || message.getContent().isBlank()) {
            return;
        }

        // Processing is @Async – returns immediately; result arrives on /topic/chat
        chatService.processMessage(sessionId, message.getContent());
    }

    /**
     * Receives the user's assignee selection and unblocks the pending
     * elicitation in {@link ElicitationHandler}.
     */
    @MessageMapping("/elicitation-response")
    public void handleElicitationResponse(ElicitationResponse response,
                                          SimpMessageHeaderAccessor accessor) {
        if (!elicitationHandler.isPending()) {
            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("ERROR",
                            "No pending elicitation – your selection was ignored."));
            return;
        }
        elicitationHandler.complete(response);
    }

    /**
     * Clears the conversation history for the current WebSocket session.
     */
    @MessageMapping("/new-chat")
    public void handleNewChat(SimpMessageHeaderAccessor accessor) {
        String sessionId = accessor.getSessionId();
        chatService.clearHistory(sessionId);
        messagingTemplate.convertAndSend("/topic/chat",
                new ServerMessage("ASSISTANT",
                        "Chat history cleared. How can I help you today?"));
    }
}
