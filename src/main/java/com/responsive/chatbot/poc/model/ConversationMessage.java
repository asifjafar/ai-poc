package com.responsive.chatbot.poc.model;

import java.io.Serializable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

/** Serializable conversation context shared by the planner, tools and workflow checkpoints. */
public record ConversationMessage(String role, String text) implements Serializable {

  /** Converts a stored Spring AI message to the graph's portable representation. */
  public static ConversationMessage from(Message message) {
    return new ConversationMessage(message.getMessageType().name(), message.getText());
  }

  /** Converts a graph conversation message back to a Spring AI message. */
  public Message toMessage() {
    return switch (role) {
      case "USER" -> new UserMessage(text);
      case "ASSISTANT" -> new AssistantMessage(text);
      default -> throw new IllegalArgumentException("Unsupported conversation role: " + role);
    };
  }
}
