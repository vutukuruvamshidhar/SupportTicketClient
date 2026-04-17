package com.supportticket.client.config;

import com.supportticket.client.model.ElicitationResponse;
import com.supportticket.client.service.ElicitationHandler;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.customizer.McpSyncClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * Registers an MCP elicitation handler on the sync MCP client.
 *
 * When the MCP server calls context.elicit() (multiple assignees found),
 * the MCP SDK calls this handler on the client side with an ElicitRequest.
 *
 * This handler:
 *  1. Calls {@link ElicitationHandler#waitForSelection(String)}, which pushes
 *     the candidate list to the browser via WebSocket and blocks until the user
 *     clicks a candidate button.
 *  2. Builds an ACCEPT ElicitResult containing selectedId + selectedName.
 *  3. Returns it to the SDK, which serialises it back to the server.
 *
 * Note: {@link McpSyncClientCustomizer#customize} receives the connection name
 * as first argument (Spring AI 1.1.x API).
 */
@Configuration
public class McpElicitationConfig {

    @Bean
    public McpSyncClientCustomizer elicitationCustomizer(ElicitationHandler elicitationHandler) {
        return (connectionName, spec) -> spec.elicitation(request -> {
            try {
                // request.message() is the human-readable candidate list from the server
                ElicitationResponse selection =
                        elicitationHandler.waitForSelection(request.message());

                // ElicitResult.content is Map<String, Object> matching AssigneeSelection schema
                Map<String, Object> content = Map.of(
                        "selectedId",   selection.getSelectedId(),
                        "selectedName", selection.getSelectedName()
                );

                return new McpSchema.ElicitResult(
                        McpSchema.ElicitResult.Action.ACCEPT,
                        content);

            } catch (Exception e) {
                return new McpSchema.ElicitResult(
                        McpSchema.ElicitResult.Action.CANCEL,
                        null);
            }
        });
    }
}
