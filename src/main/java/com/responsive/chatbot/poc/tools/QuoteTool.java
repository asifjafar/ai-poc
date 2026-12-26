package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.model.QuoteResponse;
import com.responsive.chatbot.poc.model.ToolResult;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
public class QuoteTool implements ToolDefinition {

  public static final String TOOL_NAME = "quote_tool";
  private static final String TOOL_DESCRIPTION =
      """
                    Use this tool **only** when the user explicitly asks for a quote of the day or something motivational.
                    Valid examples:
                    - "Give me a quote"
                    - "Quote of the day"
                    - "Inspire me"
                    - "Show me a motivational quote"

                    ❌ Do NOT use for:
                    - General questions (e.g., "Who built Titanic?")
                    - Historical facts or entities
                    """;
  private final WebClient webClient;

  /** Creates the quote tool using the configured HTTP client. */
  public QuoteTool(WebClient webClient) {
    this.webClient = webClient;
  }

  /** Fetches a motivational quote from the configured quote service. */
  @Tool(name = TOOL_NAME, description = TOOL_DESCRIPTION)
  public ToolResult execute() {
    QuoteResponse quote = getQuoteOfTheDay();
    return ToolResult.success(quote.getQ() + " — " + quote.getA());
  }

  private QuoteResponse getQuoteOfTheDay() {
    return webClient
        .get()
        .uri("/api/today")
        .retrieve()
        .bodyToMono(QuoteResponse[].class) // ZenQuotes returns a JSON array
        .map(quotes -> quotes[0])
        .block(); // Get the first (and only) quote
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
