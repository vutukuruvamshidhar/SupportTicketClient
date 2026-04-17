package com.supportticket.client.service;

import com.supportticket.client.model.ElicitationCandidate;
import com.supportticket.client.model.ElicitationMessage;
import com.supportticket.client.model.ElicitationResponse;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handles MCP elicitation requests that arrive when the MCP server finds
 * multiple assignees with the same name.
 *
 * Flow:
 *  1. MCP client elicitation hook calls {@link #waitForSelection(String)}.
 *  2. This service parses the candidate list from the server message, pushes
 *     it to the browser via WebSocket, and blocks on a CompletableFuture.
 *  3. The browser renders candidate buttons; the user clicks one.
 *  4. The WebSocket controller calls {@link #complete(ElicitationResponse)}.
 *  5. The blocked thread resumes and returns the chosen assignee data to the
 *     MCP client, which forwards it back to the server as an ElicitResult.
 *
 * Only one elicitation can be active at a time (single-session design).
 */
@Service
public class ElicitationHandler {

    private static final int ELICITATION_TIMEOUT_MINUTES = 5;

    // Format produced by AssigneeLookupTool.buildCandidateMessage():
    // "  - Name: Joe Smith | ID: some-guid | Email: joe@example.com"
    private static final Pattern CANDIDATE_PATTERN =
            Pattern.compile("-\\s*Name:\\s*([^|]+)\\|\\s*ID:\\s*([^|]+)\\|\\s*Email:\\s*(.+)");

    private final SimpMessagingTemplate messagingTemplate;
    private final AtomicReference<CompletableFuture<ElicitationResponse>> pendingFuture =
            new AtomicReference<>();

    public ElicitationHandler(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Sends the elicitation to the browser and blocks until the user selects
     * a candidate or the timeout elapses.
     *
     * @param serverMessage the raw message from the MCP server
     * @return the user's chosen {@link ElicitationResponse}
     * @throws RuntimeException on timeout or interruption
     */
    public ElicitationResponse waitForSelection(String serverMessage) {
        List<ElicitationCandidate> candidates = parseCandidates(serverMessage);

        CompletableFuture<ElicitationResponse> future = new CompletableFuture<>();
        pendingFuture.set(future);

        messagingTemplate.convertAndSend("/topic/elicitation",
                new ElicitationMessage(serverMessage, candidates));

        try {
            return future.get(ELICITATION_TIMEOUT_MINUTES, TimeUnit.MINUTES);
        } catch (TimeoutException e) {
            pendingFuture.set(null);
            throw new RuntimeException("Elicitation timed out – user did not respond in time.");
        } catch (Exception e) {
            pendingFuture.set(null);
            throw new RuntimeException("Elicitation failed: " + e.getMessage(), e);
        }
    }

    /**
     * Called by the WebSocket controller when the user clicks a candidate.
     * Completes the pending future so the blocked MCP thread can resume.
     */
    public void complete(ElicitationResponse response) {
        CompletableFuture<ElicitationResponse> future = pendingFuture.getAndSet(null);
        if (future != null && !future.isDone()) {
            future.complete(response);
        }
    }

    /**
     * Returns true if there is currently a pending elicitation waiting for
     * user input. Used by the controller to guard against stale responses.
     */
    public boolean isPending() {
        CompletableFuture<ElicitationResponse> f = pendingFuture.get();
        return f != null && !f.isDone();
    }

    private List<ElicitationCandidate> parseCandidates(String message) {
        List<ElicitationCandidate> candidates = new ArrayList<>();
        Matcher matcher = CANDIDATE_PATTERN.matcher(message);
        while (matcher.find()) {
            String name  = matcher.group(1).trim();
            String id    = matcher.group(2).trim();
            String email = matcher.group(3).trim();
            candidates.add(new ElicitationCandidate(id, name, email));
        }
        return candidates;
    }
}
