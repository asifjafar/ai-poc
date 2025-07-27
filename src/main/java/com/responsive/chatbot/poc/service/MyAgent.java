package com.responsive.chatbot.poc.service;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.service.UserMessage;

public interface MyAgent {
  AiMessage chat(@UserMessage String userInput);
}
