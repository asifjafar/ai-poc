package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.generateUserMap;

import com.responsive.chatbot.poc.model.ToolMetadata;
import com.responsive.chatbot.poc.model.ToolResult;
import java.util.Map;
import org.springframework.ai.tool.annotation.Tool;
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

  /** {@inheritDoc} */
  @Override
  public String name() {
    return TOOL_NAME;
  }

  /** {@inheritDoc} */
  @Override
  public String description() {
    return TOOL_DESCRIPTION;
  }

  /** {@inheritDoc} */
  @Override
  public int priority() {
    return 1;
  }

  /** {@inheritDoc} */
  @Override
  public ToolMetadata metadata() {
    return new ToolMetadata(
        TOOL_NAME,
        TOOL_DESCRIPTION,
        "When the user asks what someone ordered (e.g., 'What did Bob order?'). Only pass names, not full queries.",
        Map.of("username", "<name only, like 'Bob'>"));
  }

  /** Resolves a sample username to its user ID or returns a missing-user result. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult searchUserId(String username) {
    String userId = generateUserMap().get(username);
    return userId == null ? ToolResult.notFound("User not found.") : ToolResult.userFound(userId);
  }
}
