package com.supportticket.client.model;

/**
 * Message pushed from backend to browser via /topic/chat.
 *
 * type: ASSISTANT | THINKING | ERROR
 */
public class ServerMessage {

    private String type;
    private String content;

    public ServerMessage() {}

    public ServerMessage(String type, String content) {
        this.type = type;
        this.content = content;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }
}
