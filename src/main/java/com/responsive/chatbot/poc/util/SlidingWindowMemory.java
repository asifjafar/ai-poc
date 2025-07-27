package com.responsive.chatbot.poc.util;

import dev.langchain4j.data.message.ChatMessage;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

public class SlidingWindowMemory {
  private final int MAX_MESSAGES = 20;
  private final Deque<ChatMessage> messages = new ConcurrentLinkedDeque<>();

  public void add(ChatMessage message) {
    messages.addLast(message);
    while (messages.size() > MAX_MESSAGES) {
      messages.removeFirst();
    }
  }

  public List<ChatMessage> get() {
    return new ArrayList<>(messages);
  }
}
