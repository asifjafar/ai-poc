package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.service.VectorStoreService;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.model.ollama.OllamaLanguageModel;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class VectorSearchTool implements ToolDefinition {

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

  private final VectorStoreService vectorStoreService;
  private final OllamaLanguageModel languageModel;

  public VectorSearchTool(
      VectorStoreService vectorStoreService, OllamaLanguageModel languageModel) {
    this.vectorStoreService = vectorStoreService;
    this.languageModel = languageModel;
  }

  @Tool(name = TOOL_NAME, value = TOOL_DESCRIPTION)
  public String search(String memoryId, String query) {
    List<String> matchedChunks = vectorStoreService.searchVectorStore(query);
    String context = String.join("\n", matchedChunks);
    String engineeredPrompt =
        """
                You are a helpful HR assistant.
                Answer the question below using only the given context.

                Context:
                %s

                Question:
                %s
                """
            .formatted(context, query);

    return languageModel.generate(engineeredPrompt).content();
  }

  @Override
  public String name() {
    return TOOL_NAME;
  }

  @Override
  public String description() {
    return TOOL_DESCRIPTION;
  }
}
