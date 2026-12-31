package com.baobab.core.ai;

import com.baobab.core.utils.BaobabJsonUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.Map;

/**
 * Something the assistant can do, registered as a Spring bean. Every tool bean is offered to the model
 * automatically, in name order.
 *
 * <p>A tool runs as the signed-in user, inside their workspace, so normal permissions, record scopes and field rules
 * apply when it goes through Baobab's document APIs. A tool that reads or changes data must say so in
 * {@link #approval}; the assistant then asks the user before {@link #execute} is called.</p>
 *
 * <pre>{@code
 * @Component
 * class LeaveBalanceTool implements BaobabAiTool {
 *     public String name() { return "leave_balance"; }
 *     public String description() { return "Days of leave an employee has left this year."; }
 *     public Map<String, Object> inputSchema() {
 *         return Map.of("type", "object", "required", List.of("employee"),
 *                 "properties", Map.of("employee", Map.of("type", "string")));
 *     }
 *     public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
 *         return BaobabAiApproval.read("Employee", "Read leave balance of " + input.get("employee"));
 *     }
 *     public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
 *         return leave.balance((String) input.get("employee"));
 *     }
 * }
 * }</pre>
 */
public interface BaobabAiTool extends ToolCallback {

    /** Unique snake_case name the model calls, such as {@code search_records}. */
    String name();

    /** When and why to use the tool, written for the model. */
    String description();

    /** JSON Schema of the input object. */
    Map<String, Object> inputSchema();

    /** Whether this call needs the user's approval, and how to describe it. Defaults to no approval. */
    default BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) { return BaobabAiApproval.none(); }
    // An app's tool that keeps this default is treated as reading records: the user is asked and the read is audited.
    // Override it, returning BaobabAiApproval.none() for a tool that reads no record data.

    /** Whether the tool is offered in this context, for example only in developer mode or only with a record. */
    default boolean available(BaobabAiToolContext context) { return true; }

    /**
     * Runs the tool. The result is sent to the model as JSON; keep it small and free of secrets. Throw a Baobab
     * exception to report a failure the model can read and recover from.
     */
    Object execute(Map<String, Object> input, BaobabAiToolContext context);

    @Override
    default ToolDefinition getToolDefinition() {
        return ToolDefinition.builder().name(name()).description(description())
                .inputSchema(BaobabJsonUtils.toJson(inputSchema())).build();
    }

    @Override
    default String call(String input) { return call(input, null); }

    /** Runs the tool without asking anyone; the assistant asks first when {@link #approval} says so. */
    @Override
    default String call(String input, @Nullable ToolContext context) {
        Map<String, Object> values = BaobabJsonUtils.toMap(input);
        return BaobabJsonUtils.toJson(execute(values == null ? Map.of() : values, BaobabAiToolContext.from(context)));
    }
}
