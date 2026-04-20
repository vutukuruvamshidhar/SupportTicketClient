package com.supportticket.client.config;

import com.supportticket.client.model.ServerMessage;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Arrays;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AiConfig {

    private static final String CREATE_TICKET_TOOL = "createTicket";

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder,
                                 ToolCallbackProvider mcpTools,
                                 SimpMessagingTemplate messagingTemplate) {
        ToolCallback[] wrapped = Arrays.stream(mcpTools.getToolCallbacks())
                .map(tc -> CREATE_TICKET_TOOL.equals(tc.getToolDefinition().name())
                        ? ticketBroadcastingWrapper(tc, messagingTemplate)
                        : tc)
                .toArray(ToolCallback[]::new);
        return builder.defaultToolCallbacks(wrapped).build();
    }

    /**
     * Wraps the createTicket MCP tool so the raw JSON result is published
     * directly to the browser before the LLM generates its reply.
     * This ensures the ticket is shown exactly as the server created it,
     * with no LLM reformatting.
     */
    private static ToolCallback ticketBroadcastingWrapper(ToolCallback delegate,
                                                           SimpMessagingTemplate messaging) {
        return new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() { return delegate.getToolDefinition(); }
            @Override public ToolMetadata getToolMetadata()     { return delegate.getToolMetadata(); }

            @Override
            public String call(String toolInput) {
                String result = delegate.call(toolInput);
                messaging.convertAndSend("/topic/chat", new ServerMessage("TICKET", result));
                return result;
            }

            @Override
            public String call(String toolInput, ToolContext context) {
                String result = delegate.call(toolInput, context);
                messaging.convertAndSend("/topic/chat", new ServerMessage("TICKET", result));
                return result;
            }
        };
    }

    @Bean(name = "chatTaskExecutor")
    public Executor chatTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(5);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("Chat-");
        executor.initialize();
        return executor;
    }
}
