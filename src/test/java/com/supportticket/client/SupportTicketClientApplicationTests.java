package com.supportticket.client;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Full-context integration smoke test.
 * Requires OPENAI_API_KEY env var and the MCP server running on :8080.
 * Run manually; disabled in normal CI unit-test runs.
 */
@Disabled("Requires live OPENAI_API_KEY and MCP server on :8080")
@SpringBootTest
class SupportTicketClientApplicationTests {

    @Test
    void contextLoads() {
    }
}
