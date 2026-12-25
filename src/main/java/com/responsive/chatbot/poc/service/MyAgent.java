package com.responsive.chatbot.poc.service;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.service.UserMessage;

public interface MyAgent {
  /** Submits the planner context and returns the model response for the next action. */
  AiMessage chat(@UserMessage String userInput);
}
