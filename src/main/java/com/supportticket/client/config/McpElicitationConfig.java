package com.supportticket.client.config;

import com.supportticket.client.model.ElicitationResponse;
import com.supportticket.client.service.ElicitationHandler;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.customizer.McpSyncClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * Registers an MCP elicitation handler on the sync MCP client and declares
 * elicitation support in the client capabilities so the server knows it is
 * allowed to trigger elicitation requests.
 *
 * Without the capabilities declaration the server rejects elicitation with
 * "Elicitation not supported by the client".
 */
@Configuration
public class McpElicitationConfig {

    @Bean
    public McpSyncClientCustomizer elicitationCustomizer(ElicitationHandler elicitationHandler) {
        return (connectionName, spec) -> spec
                .capabilities(McpSchema.ClientCapabilities.builder()
                        .elicitation()
                        .build())
                .elicitation(request -> {
                    try {
                        ElicitationResponse selection =
                                elicitationHandler.waitForSelection(request.message());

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
