package com.responsive.chatbot.poc.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.stereotype.Component;

@Component
public class SimpleToolExecutor implements ToolExecutor {

  private final List<Object> tools;

  public SimpleToolExecutor(List<Object> tools) {
    this.tools = tools;
  }

  @Override
  public String execute(ToolExecutionRequest toolExecutionRequest, Object memoryId) {
    String toolName = toolExecutionRequest.name();
    String argumentsJson = toolExecutionRequest.arguments();

    ObjectMapper objectMapper = new ObjectMapper();

    for (Object toolInstance : tools) {
      for (Method method : toolInstance.getClass().getDeclaredMethods()) {
        Tool toolAnnotation = method.getAnnotation(Tool.class);
        if (toolAnnotation != null && toolAnnotation.name().equalsIgnoreCase(toolName)) {
          try {
            Object result;

            if (method.getParameterCount() == 0) {
              result = method.invoke(toolInstance);
            } else if (method.getParameterCount() == 2) {
              Map<String, Object> params =
                  (Map<String, Object>) objectMapper.readValue(argumentsJson, Map.class);
              String param1 =
                  (String)
                      params.getOrDefault(
                          "query", params.getOrDefault("username", params.get("userId")));

              result = method.invoke(toolInstance, params.get("memoryId"), param1);
            } else {
              return "Unsupported method signature in tool: " + toolName;
            }

            return result != null ? result.toString() : "null";
          } catch (Exception e) {
            return "Error executing tool '" + toolName + "': " + e.getMessage();
          }
        }
      }
    }
    return "Tool not found: " + toolName;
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
