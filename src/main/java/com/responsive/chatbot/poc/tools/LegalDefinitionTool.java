package com.responsive.chatbot.poc.tools;

import static com.responsive.chatbot.poc.constants.AppConstant.CLAUSE_COLLECTION;

import com.responsive.chatbot.poc.model.ToolResult;
import com.responsive.chatbot.poc.service.AgenticRagService;
import org.springframework.ai.chat.model.ToolContext;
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

  private final AgenticRagService ragService;

  /** Initializes the document tool with the agentic retrieval workflow. */
  public LegalDefinitionTool(AgenticRagService ragService) {
    this.ragService = ragService;
  }

  /** Answers the question using the selected collection's evaluated document evidence. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult search(String query, ToolContext context) {
    Object memoryId = context == null ? null : context.getContext().get("memoryId");
    String conversationId = memoryId instanceof String id ? id : null;
    return ragService.answer(query, CLAUSE_COLLECTION, conversationId);
  }

  /** Answers a standalone document query without a conversation cache. */
  public ToolResult search(String query) {
    return ragService.answer(query, CLAUSE_COLLECTION);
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
