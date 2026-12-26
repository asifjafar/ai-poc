package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.POLICY_COLLECTION;

import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.AgenticRagService;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

@Component
public class LeavePolicyTool implements ToolDefinition {

  public static final String TOOL_NAME = "leave_policy_tool";
  private static final String TOOL_DESCRIPTION =
      """
                    Use this tool ONLY when the user's query is specifically about leave policies such as:
                    - Sick leave
                    - Casual leave
                    - Earned leave
                    - Total leave balance

                      Valid examples:
                    - "How many sick leaves do I have?"
                    - "What is the casual leave policy?"
                    - "Tell me the total leaves I'm entitled to"

                      Do NOT use this tool for:
                    - Greetings (e.g., "Hi", "Good morning")
                    - User introductions (e.g., "I am John from Finance")
                    - Generic company questions (e.g., "Tell me about the company policies")
                    - Anything unrelated to leaves or leave types

                    Only use this tool if the user's intent clearly matches one of the above leave-related categories.""";

  private final AgenticRagService ragService;

  /** Initializes the document tool with the agentic retrieval workflow. */
  public LeavePolicyTool(AgenticRagService ragService) {
    this.ragService = ragService;
  }

  /** Answers the question using the selected collection's evaluated document evidence. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult search(String query, ToolContext context) {
    Object memoryId = context == null ? null : context.getContext().get("memoryId");
    String conversationId = memoryId instanceof String id ? id : null;
    return ragService.answer(query, POLICY_COLLECTION, conversationId);
  }

  /** Answers a standalone document query without a conversation cache. */
  public ToolResult search(String query) {
    return ragService.answer(query, POLICY_COLLECTION);
  }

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
}
