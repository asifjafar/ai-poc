package com.responsive.chatbot.poc.service;

import org.springframework.ai.chat.messages.AssistantMessage;

public interface MyAgent {
  /** Returns the planner response for the supplied graph context. */
  AssistantMessage chat(String userInput);
}
