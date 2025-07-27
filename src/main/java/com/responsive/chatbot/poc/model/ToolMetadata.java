package com.responsive.chatbot.poc.model;

import java.util.Map;

public record ToolMetadata(
    String name, String purpose, String usageHint, Map<String, String> arguments) {

  public String toPromptFormat() {
    return """

        - %s: %s

          When to use:
          %s

          Args:
          %s

        """
        .formatted(name, purpose, usageHint, formatArgs());
  }

  private String formatArgs() {
    if (arguments == null || arguments.isEmpty()) {
      return "{}";
    }

    StringBuilder sb = new StringBuilder("{ ");
    arguments.forEach(
        (k, v) -> sb.append("\"").append(k).append("\": ").append("\"").append(v).append("\", "));
    sb.setLength(sb.length() - 2); // Remove trailing comma
    sb.append(" }");
    return sb.toString();
  }
}
