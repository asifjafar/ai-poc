package com.responsive.chatbot.poc.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.ToolCall;
import com.responsive.chatbot.poc.model.ToolResult;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SimpleToolExecutor implements ToolExecutor {

  private static final Logger log = LoggerFactory.getLogger(SimpleToolExecutor.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final List<Object> tools;

  public SimpleToolExecutor(List<Object> tools) {
    this.tools = List.copyOf(tools);
  }

  // Keep the LangChain4j executor adapter available for integrations.
  @Override
  public String execute(ToolExecutionRequest request, Object memoryId) {
    try {
      Map<String, String> params =
          MAPPER.readValue(
              request.arguments(),
              new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {});
      String session = memoryId == null ? params.get("memoryId") : memoryId.toString();
      ToolResult result = execute(new ToolCall(request.name(), params), session);
      if (result.userId() != null) {
        return MAPPER.writeValueAsString(
            Map.of("tool_call", request.name(), "result", result.userId()));
      }
      return result.output();
    } catch (Exception e) {
      log.warn("Invalid tool execution request", e);
      return "Invalid tool execution request.";
    }
  }

  public ToolResult execute(ToolCall call, String memoryId) {
    for (Object toolInstance : tools) {
      for (Method method : toolInstance.getClass().getDeclaredMethods()) {
        Tool annotation = method.getAnnotation(Tool.class);
        if (annotation == null || !annotation.name().equalsIgnoreCase(call.name())) {
          continue;
        }
        try {
          Object result;
          if (method.getParameterCount() == 0) {
            result = method.invoke(toolInstance);
          } else if (method.getParameterCount() == 2) {
            String argumentKey =
                switch (annotation.name()) {
                  case UserTool.TOOL_NAME -> "username";
                  case OrderDetailsTool.TOOL_NAME -> "userId";
                  default -> "query";
                };
            String argument = call.arguments().get(argumentKey);
            if (QuoteTool.TOOL_NAME.equals(annotation.name()) && argument == null) {
              argument = ""; // The quote endpoint does not need an input parameter.
            }
            if (argument == null
                || (argument.isBlank() && !QuoteTool.TOOL_NAME.equals(annotation.name()))) {
              return ToolResult.failed("Missing required tool argument: " + argumentKey);
            }
            result = method.invoke(toolInstance, memoryId, argument);
          } else {
            return ToolResult.failed("Unsupported method signature in tool: " + call.name());
          }
          return result instanceof ToolResult structured
              ? structured
              : ToolResult.success(String.valueOf(result));
        } catch (Exception e) {
          log.warn("Tool execution failed for {}", call.name(), e);
          return ToolResult.failed("Error executing tool '" + call.name() + "'.");
        }
      }
    }
    return ToolResult.unknownTool(call.name());
  }

  public List<ToolSpecification> getToolSpecifications() {
    List<ToolSpecification> specs = new ArrayList<>();

    for (Object toolInstance : tools) {
      for (Method method : toolInstance.getClass().getDeclaredMethods()) {
        Tool annotation = method.getAnnotation(Tool.class);
        if (annotation != null) {
          // Dynamically infer common parameter names
          List<String> paramNames = new ArrayList<>();
          if (method.getParameterCount() == 2) {
            paramNames.add("memoryId");
            paramNames.add("query"); // or username/userId based on your logic
          }

          // Build minimal JSON Schema for known param combinations
          JsonObjectSchema jsonSchema = null;

          ToolSpecification spec =
              ToolSpecification.builder()
                  .name(annotation.name())
                  .description(Arrays.toString(annotation.value()))
                  .parameters(jsonSchema)
                  .build();

          specs.add(spec);
        }
      }
    }

    return specs;
  }
}
