package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.generateUserMap;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.ToolMetadata;
import dev.langchain4j.agent.tool.Tool;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
public class UserTool implements ToolDefinition {

  public static final String TOOL_NAME = "user_tool";
  private static final String TOOL_DESCRIPTION =
      """
                    Use this tool for any user query that implies or requests order details for a specific person by name,
                    even if the sentence structure varies.

                       Example queries:
                    - "What did Alice order?"
                    - "Show me Bob's order details"
                    - "Order info for Priya"
                    - "Tell me what John purchased"
                    - "What has Ramesh bought recently?"

                     Behavior:
                    - Extract ONLY the name (e.g., 'Bob')
                    - Do NOT pass the full query

                     Do NOT trigger this for:
                    - General questions
                    - Questions about someone’s location, job, or identity
                    """;

  private static final String USER_NOT_FOUND = "Not Found.";

  @Override
  public String name() {
    return TOOL_NAME;
  }

  @Override
  public String description() {
    return TOOL_DESCRIPTION;
  }

  @Override
  public int priority() {
    return 1;
  }

  @Override
  public ToolMetadata metadata() {
    return new ToolMetadata(
        TOOL_NAME,
        TOOL_DESCRIPTION,
        "When the user asks what someone ordered (e.g., 'What did Bob order?'). Only pass names, not full queries.",
        Map.of("username", "<name only, like 'Bob'>"));
  }

  @Tool(name = TOOL_NAME, value = TOOL_DESCRIPTION)
  public String searchUserId(String memoryId, String username) throws JsonProcessingException {
    String userId = generateUserMap().getOrDefault(username, USER_NOT_FOUND);
    if (Objects.equals(userId, USER_NOT_FOUND)) {
      return "User not found.";
    }
    Map<String, Object> serializableResult =
        Map.of(
            "tool_call", TOOL_NAME,
            "result", userId);
    return new ObjectMapper().writeValueAsString(serializableResult);
  }
}
