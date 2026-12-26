package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.POLICY_COLLECTION;

import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.VectorStoreService;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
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

  private final VectorStoreService vectorStoreService;
  private final ChatClient languageModel;

  /** Initializes the leave-policy tool with document retrieval and the configured chat client. */
  public LeavePolicyTool(VectorStoreService vectorStoreService, ChatClient languageModel) {
    this.vectorStoreService = vectorStoreService;
    this.languageModel = languageModel;
  }

  /** Retrieves leave-policy passages and generates an answer using the retrieved context. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult search(String query) {
    List<String> matchedChunks = vectorStoreService.searchVectorStore(query, POLICY_COLLECTION);
    if (matchedChunks.isEmpty()) {
      return ToolResult.notFound("No document passages could be retrieved for this question.");
    }
    String context = String.join("\n", matchedChunks);
    String engineeredPrompt =
        """
    Answer the following question using the provided policy chunks.
    Combine relevant information from multiple chunks, even if they are from different sections.
    Do not assume or invent information not explicitly present in the chunks.

    Policy Chunks:
    %s

    Question:
    %s
    """
            .formatted(context, query);

    return ToolResult.success(languageModel.prompt().user(engineeredPrompt).call().content());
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
