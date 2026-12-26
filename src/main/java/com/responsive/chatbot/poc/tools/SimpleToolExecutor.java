package com.responsive.chatbot.poc.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.ConversationMessage;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.observability.PocMetrics;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

public class SimpleToolExecutor {
  private static final Logger log = LoggerFactory.getLogger(SimpleToolExecutor.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final Map<String, ToolCallback> callbacks;
  private final PocMetrics metrics;

  /** Registers Spring AI callbacks for the application tools. */
  public SimpleToolExecutor(PocMetrics metrics, List<?> tools) {
    this.metrics = metrics;
    Map<String, ToolCallback> registered = new LinkedHashMap<>();
    for (ToolCallback callback : ToolCallbacks.from(tools.toArray())) {
      String name = callback.getToolDefinition().name();
      if (registered.putIfAbsent(name, callback) != null) {
        throw new IllegalArgumentException("Duplicate tool: " + name);
      }
    }
    callbacks = Map.copyOf(registered);
  }

  /** Invokes a registered Spring AI tool with the graph-owned session context. */
  public ToolResult execute(ToolCall call, String memoryId) {
    return execute(call, memoryId, List.of());
  }

  /** Invokes a tool with application-controlled conversation identity and context. */
  public ToolResult execute(ToolCall call, String memoryId, List<ConversationMessage> history) {
    String stage = callbacks.containsKey(call.name()) ? call.name() : "unknown";
    return metrics.measure(
        "app.ai.tool.execution",
        stage,
        () -> invoke(call, memoryId, history),
        result -> result.status().name());
  }

  private ToolResult invoke(ToolCall call, String memoryId, List<ConversationMessage> history) {
    ToolCallback callback = callbacks.get(call.name());
    if (callback == null) {
      return ToolResult.unknownTool(call.name());
    }
    String key =
        switch (call.name()) {
          case UserTool.TOOL_NAME -> "username";
          case OrderDetailsTool.TOOL_NAME -> "userId";
          default -> "query";
        };
    String argument = call.arguments().get(key);
    boolean quote = QuoteTool.TOOL_NAME.equals(call.name());
    if (!quote && (argument == null || argument.isBlank())) {
      return ToolResult.failed("Missing required tool argument: " + key);
    }
    try {
      String arguments = MAPPER.writeValueAsString(quote ? Map.of() : Map.of(key, argument));
      String result =
          callback.call(
              arguments,
              new ToolContext(Map.of("memoryId", memoryId, "conversationHistory", history)));
      return MAPPER.readValue(result, ToolResult.class);
    } catch (Exception e) {
      log.warn("Tool execution failed for {}", call.name(), e);
      return ToolResult.failed("Error executing tool '" + call.name() + "'.");
    }
  }
}
