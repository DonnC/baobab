package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiExecution;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.ai.tools.FormTools;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.part.ToolResultPart;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * The assistant's tools for AI clients outside Baobab, at {@code /mcp}. Spring AI speaks the protocol; a call runs as
 * the user whose token or API credentials came with it, with the same checks and audit as in Desk.
 */
@Configuration
@ConditionalOnProperty(name = "spring.ai.mcp.server.enabled", havingValue = "true")
class AiMcpServer {
    private static final String CONVERSATION = "mcp";
    /** A client outside Desk has no form open and no source to work on. */
    private static final BaobabAiToolContext NOWHERE = new BaobabAiToolContext(CONVERSATION, null, null, false);

    @Bean
    List<SyncToolSpecification> assistantToolsForMcp(AiToolbox toolbox, BaobabAiProperties site, BaobabSecurityService security,
                                                     AiSettingsService settings) {
        return toolbox.own().stream().filter(tool -> !FormTools.NAME.equals(AiToolbox.name(tool)))
                .map(tool -> keepingNulls(McpToolUtils.toStatelessSyncToolSpecification(new Guarded(tool, toolbox, site, security, settings), null),
                        new Guarded(tool, toolbox, site, security, settings))).toList();
    }

    /** Writes the arguments with JSON nulls kept, so `null` (clearing a field) reaches the tool. */
    private static final JsonMapper ARGUMENTS = JsonMapper.builder().build();

    /** The library's spec, with a call handler that does not drop null arguments when it turns them back into text. */
    private static SyncToolSpecification keepingNulls(SyncToolSpecification spec, Guarded guarded) {
        return SyncToolSpecification.builder().tool(spec.tool()).callHandler((context, request) -> {
            try {
                String text = guarded.call(ARGUMENTS.writeValueAsString(request.arguments() == null ? Map.of() : request.arguments()));
                return io.modelcontextprotocol.spec.McpSchema.CallToolResult.builder().addTextContent(text).isError(false).build();
            } catch (RuntimeException failure) {
                return io.modelcontextprotocol.spec.McpSchema.CallToolResult.builder()
                        .addTextContent(String.valueOf(failure.getMessage())).isError(true).build();
            }
        }).build();
    }

    private record Guarded(ToolCallback tool, AiToolbox toolbox, BaobabAiProperties site, BaobabSecurityService security,
                           AiSettingsService settings)
            implements ToolCallback {

        @Override
        public ToolDefinition getToolDefinition() { return tool.getToolDefinition(); }

        @Override
        public String call(String input) {
            if (!site.isEnabled()) throw new BaobabAiException(BaobabAiException.Reason.DISABLED, "The assistant is turned off on this site.");
            // The workspace's own switch in AI Settings covers MCP too, not only the chat.
            if (!settings.resolve(TenantContext.requireTenantId()).enabled())
                throw new BaobabAiException(BaobabAiException.Reason.DISABLED,
                        "The assistant is not turned on for this workspace. An administrator can turn it on in AI Settings.");
            if (!security.hasDocumentPermission(BaobabConstants.Resources.AI_CONVERSATION, "CREATE")) {
                throw new BaobabPermissionDeniedException("Not permitted to use the assistant");
            }
            ToolCall call = new ToolCall(UUID.randomUUID().toString(), "function", AiToolbox.name(tool), input);
            AiToolbox.Request request = toolbox.prepare(call.id(), call, toolbox.usable(NOWHERE), NOWHERE);
            if (request.refusal() == null && !site.getMcp().isAllowChanges() && changes(request.approval().kind())) {
                request = new AiToolbox.Request(call.id(), call, tool, Map.of(), request.approval(),
                        BaobabAiExecution.denied("change data or run SQL from here; an administrator can allow it"));
            }
            ToolResultPart result = toolbox.run(request, "asked_by_client", NOWHERE, CONVERSATION);
            String text = result.toToolResponse().responseData();
            if (result.isError()) throw new BaobabValidationException(text);
            return text;
        }

        private static boolean changes(BaobabAiApproval.Kind kind) {
            return kind != BaobabAiApproval.Kind.NONE && kind != BaobabAiApproval.Kind.READ;
        }
    }
}
