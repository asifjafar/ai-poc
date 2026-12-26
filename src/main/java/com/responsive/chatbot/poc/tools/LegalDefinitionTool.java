package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.CLAUSE_COLLECTION;

import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.VectorStoreService;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

@Component
public class LegalDefinitionTool implements ToolDefinition {
  public static final String TOOL_NAME = "legal_definition_tool";
  private static final String TOOL_DESCRIPTION =
      """
                    Use this tool ONLY when the user's query is specifically about the General Clauses Act, 1897, such as:
                    - Meaning or definition of terms used in Indian laws
                    - Interpretation of legal clauses or provisions
                    - Applicability or scope of specific legal terminology

                    Valid examples:
                    - "What does 'immovable property' mean under Indian law?"
                    - "Define 'Central Act' as per the General Clauses Act"
                    - "How is 'month' interpreted legally in Indian statutes?"

                    Do NOT use this tool for:
                    - Company-specific policies (e.g., "What is the leave encashment policy?")
                    - Casual questions unrelated to law (e.g., "Hi", "How’s the weather?")
                    - Queries about other legal acts or recent judgments
                    - Personal legal advice (e.g., "Should I file a complaint?")

                    Only use this tool if the user's intent clearly matches one of the above categories related to the General Clauses Act, 1897.
                    """;

  private final VectorStoreService vectorStoreService;
  private final ChatClient languageModel;

  /**
   * Initializes the legal definition tool with document retrieval and the configured chat client.
   */
  public LegalDefinitionTool(VectorStoreService vectorStoreService, ChatClient languageModel) {
    this.vectorStoreService = vectorStoreService;
    this.languageModel = languageModel;
  }

  /** Retrieves legal passages and generates an answer grounded in the retrieved context. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult search(String query) {
    List<String> matchedChunks = vectorStoreService.searchVectorStore(query, CLAUSE_COLLECTION);
    if (matchedChunks.isEmpty()) {
      return ToolResult.notFound("No document passages could be retrieved for this question.");
    }
    String context = String.join("\n", matchedChunks);
    String engineeredPrompt =
        """
                You are a helpful legal assistant.

                Answer the question below using only the provided legal context.
                Quote exact definitions and clauses where possible.
                If a specific interpretation or definition (e.g. “shall be deemed”) is found, cite it directly.

                Context:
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
