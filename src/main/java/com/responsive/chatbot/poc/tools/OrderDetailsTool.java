package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.generateDummyOrders;

import com.responsive.chatbot.poc.model.ToolMetadata;
import com.responsive.chatbot.poc.model.ToolResult;
import java.util.Map;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

@Component
public class OrderDetailsTool implements ToolDefinition {

  public static final String TOOL_NAME = "order_tool";
  private static final String TOOL_DESCRIPTION =
      """
                    Retrieves detailed order information using a userId.

                    IMPORTANT:
                    - This tool MUST NOT be called unless a valid **userId** is explicitly present in the arguments.
                    - NEVER call this tool directly from user messages that are phrased as questions or contain names (e.g., 'Where does Alice work?').
                    - For a named order lookup, call `user_tool` first and wait for its result. If the userId was provided explicitly, use it directly.

                       When to use:
                    - Only when you already have the userId (e.g., 'U002').
                    - Do NOT infer or guess the userId from a name.

                       Example flow:
                    1. user_tool({ "username": "Alice" }) ➝ returns userId 'U001'
                    2. order_tool({ "userId": "U001" }) ➝ returns full order details

                       Returns:
                    - A list of ordered items including product name, quantity, and price.""";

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
    return 2;
  }

  /** {@inheritDoc} */
  @Override
  public ToolMetadata metadata() {
    return new ToolMetadata(
        TOOL_NAME,
        TOOL_DESCRIPTION,
        "When the user provides a userId or as a follow-up to user_tool tool call.",
        Map.of("userId", "< someUserId >"));
  }

  /** Finds the latest sample order for a user ID and reports when no order exists. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult getOrderDetails(String userId) {
    return generateDummyOrders().stream()
        .filter(x -> x.getUserId().equals(userId))
        .reduce((first, last) -> last)
        .map(order -> ToolResult.success(order.getOrderDetails()))
        .orElseGet(() -> ToolResult.notFound("Order not found."));
  }
}
