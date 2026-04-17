package com.supportticket.client.model;

/**
 * Message sent from the browser to the backend via WebSocket (/app/chat).
 */
public class ChatMessage {

    private String content;

    public ChatMessage() {}

    public ChatMessage(String content) {
        this.content = content;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }
}
