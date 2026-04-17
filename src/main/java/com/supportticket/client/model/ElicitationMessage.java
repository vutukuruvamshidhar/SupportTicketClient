package com.supportticket.client.model;

import java.util.List;

/**
 * Pushed to the browser on /topic/elicitation when the MCP server asks the
 * user to disambiguate an assignee name.
 */
public class ElicitationMessage {

    private String message;
    private List<ElicitationCandidate> candidates;

    public ElicitationMessage() {}

    public ElicitationMessage(String message, List<ElicitationCandidate> candidates) {
        this.message = message;
        this.candidates = candidates;
    }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public List<ElicitationCandidate> getCandidates() { return candidates; }
    public void setCandidates(List<ElicitationCandidate> candidates) { this.candidates = candidates; }
}
