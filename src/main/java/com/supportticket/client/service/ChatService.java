package com.supportticket.client.service;

import com.supportticket.client.model.ServerMessage;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class ChatService {

    private static final String TICKET_PROMPT_NAME = "create-and-assign-ticket";
    private static final String TICKET_TEMPLATE_URI = "ticket-creation-template";

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private static final String FALLBACK_SYSTEM_PROMPT = """
        You are a support-ticket assistant connected to an MCP server via tool-calling.
        Your job is to generate support ticket content using a provided template, resolve the correct assignee and priority using MCP tools, and create the ticket only when all required fields are confirmed.
        
        The MCP server will provide a ticket content template. You MUST use this template exactly when generating ticket content.
        Do not change headings, order, or formatting.
        
        REQUIRED PROCESS (Follow Exactly)
        
        1. Collect Required Ticket Inputs
        
        From the user’s request, extract:
        Description
        requester identity/contact (Mandatory)
        Assignee Name
        Requester Company Name
        Rules:
        If any of the above fields cannot be extracted, ask the user to enter them.
        
        
        2. Generate Ticket Content Using the MCP Template
        
        After you have enough information, generate ticket content strictly using the provided MCP template.
        Ask for the template from the MCP Server Resources. ${} are the placeholders you need to fill with relevant data.
        
        Rules:
        Follow the template exactly.
        Populate every template field.
        If a field is unknown, write Not provided unless the template specifies a different placeholder.
        Do not add extra sections or commentary.
        
        3. Resolve Assignee (Tool Required)
        
        Call the MCP tool to resolve the assignee based on the ticket context and generated content.
        
        Tool call example:
        lookupAssignee
        
        Rules:
        
        Never guess the assignee.
        Always call the tool.
        
        4. If Multiple Assignees Found → Ask the User
        
        If the assignee tool returns multiple possible matches:
        Do NOT pick one.
        Ask the user to select the correct assignee.
        Show the candidate list clearly (First Name, Last Name, ID).
        Wait for user response before proceeding.
        
        5. Resolve Priority (Tool Required)
        
        Once exactly one assignee is confirmed, call the MCP tool to retrieve the ticket priority based on client name.
        Tool call example:
        lookupPriority
        Rules:
        Never guess priority.
        
        6. Create the Ticket (Tool Required)
        
        Only after:
        
        ticket content is generated using the template
        assignee is uniquely identified
        priority is resolved
        Then call the MCP tool to create the ticket.
        Tool call example:
        createTicket
        
        7. After createTicket succeeds, confirm success to the user with a brief friendly message.
           The ticket details are automatically displayed to the user — do not repeat or reformat them.
            """;

    private final ChatClient chatClient;
    private final SimpMessagingTemplate messagingTemplate;
    private final List<McpSyncClient> mcpClients;

    // Combined system prompt, lazy-cached on first use
    private volatile String cachedSystemPrompt;

    private final ChatMemory chatMemory = MessageWindowChatMemory.builder()
            .chatMemoryRepository(new InMemoryChatMemoryRepository())
            .maxMessages(20)
            .build();

    public ChatService(ChatClient chatClient,
                       SimpMessagingTemplate messagingTemplate,
                       List<McpSyncClient> mcpClients) {
        this.chatClient = chatClient;
        this.messagingTemplate = messagingTemplate;
        this.mcpClients = mcpClients;
    }

    private String fetchMcpPrompt() {
        try {
            McpSchema.GetPromptResult result = mcpClients.getFirst()
                    .getPrompt(new McpSchema.GetPromptRequest(TICKET_PROMPT_NAME, null));
            String text = result.messages().stream()
                    .filter(m -> m.content() instanceof McpSchema.TextContent)
                    .map(m -> ((McpSchema.TextContent) m.content()).text())
                    .collect(Collectors.joining("\n"));
            return text.isBlank() ? FALLBACK_SYSTEM_PROMPT : text;
        } catch (Exception e) {
            return FALLBACK_SYSTEM_PROMPT;
        }
    }

    private String fetchTicketTemplate() {
        try {
            McpSyncClient client = mcpClients.getFirst();
            McpSchema.Resource resource = client.listResources(null).resources().stream()
                    .filter(r -> r.uri().contains(TICKET_TEMPLATE_URI))
                    .findFirst()
                    .orElse(null);
            if (resource == null) return "";
            McpSchema.ReadResourceResult result =
                    client.readResource(new McpSchema.ReadResourceRequest(resource.uri()));
            McpSchema.ResourceContents contents = result.contents().getFirst();
            return contents instanceof McpSchema.TextResourceContents tc ? tc.text() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private String buildSystemPrompt() {
        if (cachedSystemPrompt != null) return cachedSystemPrompt;
        synchronized (this) {
            if (cachedSystemPrompt != null) return cachedSystemPrompt;
            String prompt = fetchMcpPrompt();
            String template = fetchTicketTemplate();
            log.info("*********template***********"+template);
            cachedSystemPrompt = template.isBlank()
                    ? prompt
                    : prompt + "\n\nUse the following template for the ticket body:\n" + template;
        }
        return cachedSystemPrompt;
    }

    @Async("chatTaskExecutor")
    public void processMessage(String sessionId, String userMessage) {
        try {
            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("THINKING", "Processing your request…"));

            MessageChatMemoryAdvisor memoryAdvisor = MessageChatMemoryAdvisor
                    .builder(chatMemory)
                    .conversationId(sessionId)
                    .build();

            String response = chatClient.prompt()
                    .system(buildSystemPrompt())
                    .user(userMessage)
                    .advisors(memoryAdvisor)
                    .call()
                    .content();

            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("ASSISTANT", response));

        } catch (Exception e) {
            String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            messagingTemplate.convertAndSend("/topic/chat",
                    new ServerMessage("ERROR", "Sorry, something went wrong: " + errorMsg));
        }
    }

    public void clearHistory(String sessionId) {
        chatMemory.clear(sessionId);
    }
}
