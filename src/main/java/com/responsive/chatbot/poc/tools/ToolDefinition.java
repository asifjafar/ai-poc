package com.responsive.chatbot.poc.tools;

import com.responsive.chatbot.poc.model.ToolMetadata;
import java.util.Map;

public interface ToolDefinition {
  /** The name of the tool (must match the value in @Tool.name()). */
  String name();

  /** The description of what the tool does (matches @Tool.value()). */
  String description();

  /** Optional priority for prompt ordering. Lower = higher priority. */
  default int priority() {
    return 100;
  }

  /** Tool metadata used for prompt generation. */
  default ToolMetadata metadata() {
    return new ToolMetadata(
        name(),
        description(),
        "When the user query matches the tool's purpose.",
        Map.of("query", "<your question>"));
  }
}
