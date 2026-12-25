package com.responsive.chatbot.poc.model;

import java.io.Serializable;
import java.util.Map;

/** A named tool invocation with immutable string arguments. */
public record ToolCall(String name, Map<String, String> arguments) implements Serializable {
  /** Copies arguments into an immutable map for safe storage in graph state. */
  public ToolCall {
    arguments = Map.copyOf(arguments);
  }
}
