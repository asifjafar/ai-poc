package com.responsive.chatbot.poc.tools;

import static dev.langchain4j.data.message.AiMessage.aiMessage;
import static dev.langchain4j.data.message.UserMessage.userMessage;

import com.responsive.chatbot.poc.util.SessionMemoryManager;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.ollama.OllamaLanguageModel;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
            - asking general knowledge questions (e.g., 'What is the capital of France?').

            NEVER use this tool for:
            - queries involving a specific person (e.g., 'What did Bob order?'),
            - or anything requiring specialized tool execution (e.g., order lookup, leave info).

            Parameters expected (must be present in the tool execution arguments):
            - query (String): The user's actual message (casual or general in nature).

            Always return ONLY the tool name and both parameters if the input qualifies.
            """;

  private final OllamaLanguageModel languageModel;
  private final SessionMemoryManager sessionMemoryManager;

  public GeneralChatTool(
      OllamaLanguageModel languageModel, SessionMemoryManager sessionMemoryManager) {
    this.languageModel = languageModel;
    this.sessionMemoryManager = sessionMemoryManager;
  }

  @Tool(name = TOOL_NAME, value = TOOL_DESCRIPTION)
  public String search(String memoryId, String query) {
    ChatMemory memory = sessionMemoryManager.get(memoryId);
    memory.add(userMessage(query));

    String prompt = buildPrompt(memory.messages(), query);
    log.debug("Session [{}] → Prompt:\n{}", memoryId, prompt);
    String response = languageModel.generate(prompt).content();

    // Add AI response to memory for history
    memory.add(aiMessage(response));
    return response;
  }

  @Override
  public String name() {
    return TOOL_NAME;
  }

  @Override
  public String description() {
    return TOOL_DESCRIPTION;
  }

  private String buildPrompt(List<ChatMessage> messages, String latestQuery) {
    StringBuilder promptBuilder = new StringBuilder("=== Conversation History ===\n");
    // Build prompt using history
    for (ChatMessage message : messages) {
      if (message instanceof SystemMessage sm) {
        promptBuilder.append("System: ").append(sm.text()).append("\n");
      } else if (message instanceof UserMessage um) {
        promptBuilder.append("User: ").append(um.singleText()).append("\n");
      } else if (message instanceof AiMessage am) {
        promptBuilder.append("Assistant: ").append(am.text()).append("\n");
      }
    }

    promptBuilder
        .append("\n=== Latest User Question ===\n")
        .append("User: ")
        .append(latestQuery)
        .append("\n")
        .append("Assistant:");

    return promptBuilder.toString();
  }
}
