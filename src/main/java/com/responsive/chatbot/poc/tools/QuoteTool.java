package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.model.QuoteResponse;
import dev.langchain4j.agent.tool.Tool;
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

  public QuoteTool(WebClient webClient) {
    this.webClient = webClient;
  }

  @Tool(name = TOOL_NAME, value = TOOL_DESCRIPTION)
  public Object execute(String memoryId, String arg) {
    QuoteResponse quote = getQuoteOfTheDay();
    return quote.getQ() + " — " + quote.getA();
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

  @Override
  public String name() {
    return TOOL_NAME;
  }

  @Override
  public String description() {
    return TOOL_DESCRIPTION;
  }
}
