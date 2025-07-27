package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.model.QuoteResponse;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
public class QuoteTool implements ToolDefinition {

  public static final String TOOL_NAME = "quote_tool";
  private static final String TOOL_DESCRIPTION =
      "Return this message when user asks for quote of the day.";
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
