package com.supportticket.client.service;

import com.supportticket.client.model.ElicitationCandidate;
import com.supportticket.client.model.ElicitationMessage;
import com.supportticket.client.model.ElicitationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

/**
 * Unit tests for {@link ElicitationHandler}.
 *
 * The handler's core contract:
 *  1. Parses candidate lines from the server message.
 *  2. Sends an {@link ElicitationMessage} to /topic/elicitation.
 *  3. Blocks until {@link ElicitationHandler#complete(ElicitationResponse)} is called.
 *  4. {@link ElicitationHandler#isPending()} reflects the active state correctly.
 *  5. Handles edge cases: double-complete, no candidates, interruption.
 */
@ExtendWith(MockitoExtension.class)
class ElicitationHandlerTest {

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    private ElicitationHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ElicitationHandler(messagingTemplate);
    }

    // ── isPending ─────────────────────────────────────────────────────────────

    @Test
    void isPending_returnsFalse_whenNoElicitationStarted() {
        assertThat(handler.isPending()).isFalse();
    }

    @Test
    @Timeout(3)
    void isPending_returnsFalse_afterElicitationCompleted() throws Exception {
        String message = "  - Name: Joe Smith | ID: id-001 | Email: joe@example.com";
        completeAfterDelay(new ElicitationResponse("id-001", "Joe Smith"), 50);

        handler.waitForSelection(message);

        assertThat(handler.isPending()).isFalse();
    }

    // ── complete ──────────────────────────────────────────────────────────────

    @Test
    void complete_doesNotThrow_whenNoPendingFuture() {
        assertThatCode(() -> handler.complete(new ElicitationResponse("id", "name")))
                .doesNotThrowAnyException();
    }

    @Test
    @Timeout(3)
    void complete_calledTwice_secondCallIsIgnored() throws Exception {
        String message = "  - Name: Joe Smith | ID: id-001 | Email: joe@example.com";
        ElicitationResponse first  = new ElicitationResponse("id-001", "Joe Smith");
        ElicitationResponse second = new ElicitationResponse("id-002", "Other Joe");

        completeAfterDelay(first, 50);
        ElicitationResponse result = handler.waitForSelection(message);

        // Second complete arrives after future is already done
        handler.complete(second);

        assertThat(result.getSelectedId()).isEqualTo("id-001");
        assertThat(handler.isPending()).isFalse();
    }

    // ── waitForSelection – candidate parsing ──────────────────────────────────

    @Test
    @Timeout(3)
    void waitForSelection_parsesOneCandidateCorrectly() throws Exception {
        String message = "Multiple users were found.\n"
                + "  - Name: Joe Smith | ID: id-001 | Email: joe.smith@acme.com";
        completeAfterDelay(new ElicitationResponse("id-001", "Joe Smith"), 50);

        handler.waitForSelection(message);

        ElicitationMessage sent = captureElicitationMessage();
        assertThat(sent.getCandidates()).hasSize(1);

        ElicitationCandidate candidate = sent.getCandidates().get(0);
        assertThat(candidate.getId()).isEqualTo("id-001");
        assertThat(candidate.getName()).isEqualTo("Joe Smith");
        assertThat(candidate.getEmail()).isEqualTo("joe.smith@acme.com");
    }

    @Test
    @Timeout(3)
    void waitForSelection_parsesTwoCandidatesCorrectly() throws Exception {
        String message = "Multiple users were found.\n"
                + "  - Name: Joe Smith | ID: id-001 | Email: joe.smith@acme.com\n"
                + "  - Name: Joe Doe   | ID: id-002 | Email: joe.doe@acme.com";
        completeAfterDelay(new ElicitationResponse("id-002", "Joe Doe"), 50);

        handler.waitForSelection(message);

        List<ElicitationCandidate> candidates = captureElicitationMessage().getCandidates();
        assertThat(candidates).hasSize(2);
        assertThat(candidates).extracting(ElicitationCandidate::getId)
                .containsExactly("id-001", "id-002");
        assertThat(candidates).extracting(ElicitationCandidate::getName)
                .containsExactly("Joe Smith", "Joe Doe");
    }

    @Test
    @Timeout(3)
    void waitForSelection_producesNoCandidates_whenNoLinesMatch() throws Exception {
        String message = "This message has no candidate lines.";
        completeAfterDelay(new ElicitationResponse("id", "name"), 50);

        handler.waitForSelection(message);

        assertThat(captureElicitationMessage().getCandidates()).isEmpty();
    }

    @Test
    @Timeout(3)
    void waitForSelection_includesRawMessageInWebSocketPayload() throws Exception {
        String message = "  - Name: Alice | ID: alice-id | Email: alice@example.com";
        completeAfterDelay(new ElicitationResponse("alice-id", "Alice"), 50);

        handler.waitForSelection(message);

        assertThat(captureElicitationMessage().getMessage()).isEqualTo(message);
    }

    // ── waitForSelection – response forwarding ────────────────────────────────

    @Test
    @Timeout(3)
    void waitForSelection_returnsResponseProvidedByComplete() throws Exception {
        String message = "  - Name: Joe Smith | ID: id-001 | Email: joe@example.com";
        ElicitationResponse expected = new ElicitationResponse("id-001", "Joe Smith");
        completeAfterDelay(expected, 50);

        ElicitationResponse result = handler.waitForSelection(message);

        assertThat(result.getSelectedId()).isEqualTo("id-001");
        assertThat(result.getSelectedName()).isEqualTo("Joe Smith");
    }

    @Test
    @Timeout(3)
    void waitForSelection_sendsElicitationToCorrectTopic() throws Exception {
        String message = "  - Name: Joe | ID: id | Email: joe@test.com";
        completeAfterDelay(new ElicitationResponse("id", "Joe"), 50);

        handler.waitForSelection(message);

        verify(messagingTemplate).convertAndSend(eq("/topic/elicitation"),
                org.mockito.ArgumentMatchers.any(ElicitationMessage.class));
    }

    // ── waitForSelection – interruption ───────────────────────────────────────

    @Test
    @Timeout(3)
    void waitForSelection_throwsRuntimeException_whenThreadInterrupted() {
        String message = "  - Name: Joe | ID: id | Email: joe@test.com";

        // Interrupt the test thread shortly after waitForSelection starts blocking
        Thread testThread = Thread.currentThread();
        CompletableFuture.runAsync(() -> {
            try { Thread.sleep(80); } catch (InterruptedException ignored) {}
            testThread.interrupt();
        });

        assertThatThrownBy(() -> handler.waitForSelection(message))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Elicitation failed");

        // Clear interrupted status so JUnit does not see a stray interrupt
        Thread.interrupted();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private void completeAfterDelay(ElicitationResponse response, long delayMs) {
        CompletableFuture.runAsync(() -> {
            try { Thread.sleep(delayMs); } catch (InterruptedException ignored) {}
            handler.complete(response);
        });
    }

    private ElicitationMessage captureElicitationMessage() {
        ArgumentCaptor<ElicitationMessage> captor =
                ArgumentCaptor.forClass(ElicitationMessage.class);
        verify(messagingTemplate).convertAndSend(
                eq("/topic/elicitation"), captor.capture());
        return captor.getValue();
    }
}
