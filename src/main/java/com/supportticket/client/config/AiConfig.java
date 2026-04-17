package com.supportticket.client.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Configures the Spring AI ChatClient with MCP tools and the async executor
 * used to process chat messages without blocking WebSocket handler threads.
 */
@Configuration
@EnableAsync
public class AiConfig {

    /**
     * ChatClient pre-loaded with every tool exposed by the MCP server
     * (lookupAssignee, lookupPriority, createTicket).
     *
     * ToolCallbackProvider is auto-created by Spring AI MCP client
     * auto-configuration when spring.ai.mcp.client.toolcallback.enabled=true.
     */
    @Bean
    public ChatClient chatClient(ChatClient.Builder builder,
                                 ToolCallbackProvider mcpTools) {
        return builder
                .defaultToolCallbacks(mcpTools)
                .build();
    }

    /**
     * Dedicated thread pool for async chat processing.
     * Keeps WebSocket I/O threads free while OpenAI + MCP calls run.
     */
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
