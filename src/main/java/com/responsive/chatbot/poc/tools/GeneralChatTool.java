package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.model.ConversationMessage;
import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.ModelRouting;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

@Component
public class GeneralChatTool implements ToolDefinition {
  private static final Logger log = LoggerFactory.getLogger(GeneralChatTool.class);
  public static final String TOOL_NAME = "general_chat_tool";
  private static final String TOOL_DESCRIPTION =
      """
          Use this tool ONLY when the user is:
          - initiating casual conversation (e.g., 'Hi', 'Hello', 'I am John'),
          - engaging in small talk (e.g., 'How are you?', 'What's up?'), or
          - asking general knowledge questions (e.g., 'What is the capital of France?') or math question.

          Additionally, use this tool as a fallback when you are NOT confident about which specific tool to call,
          or when the query doesn't clearly match any available tool's expected purpose.

          NEVER use this tool for:
          - queries involving a specific person (e.g., 'What did Bob order?'),
          - or anything requiring specialized tool execution (e.g., order lookup, leave info, quotes, policies).

          Parameters expected (must be present in the tool execution arguments):
          - query (String): The user's actual message (casual, general, or fallback).

          Always return ONLY the tool name and query argument if the input qualifies or when no other tool is appropriate.
          """;

  private final ChatClient languageModel;
  private final ModelRouting routing;

  /** Initializes general chat with the configured model client. */
  public GeneralChatTool(ChatClient languageModel, ModelRouting routing) {
    this.languageModel = languageModel;
    this.routing = routing;
  }

  /** Generates a conversational answer using the graph-owned conversation snapshot. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult search(String query, ToolContext context) {
    @SuppressWarnings("unchecked")
    List<ConversationMessage> history =
        (List<ConversationMessage>)
            context.getContext().getOrDefault("conversationHistory", List.of());
    var request = languageModel.prompt();
    var options = routing.options(ModelRouting.Role.GENERATION);
    if (options != null) request = request.options(options);
    String response =
        request
            .system(
                "You are a helpful assistant. Use conversation history to answer the latest question.")
            .messages(history.stream().map(ConversationMessage::toMessage).toList())
            .user(query)
            .call()
            .content();
    return ToolResult.success(response);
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
