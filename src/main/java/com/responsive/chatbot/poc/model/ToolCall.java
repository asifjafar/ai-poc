package com.responsive.chatbot.poc.model;

import java.io.Serializable;
import java.util.Map;

public record ToolCall(String name, Map<String, String> arguments) implements Serializable {
  public ToolCall {
    arguments = Map.copyOf(arguments);
  }
}
