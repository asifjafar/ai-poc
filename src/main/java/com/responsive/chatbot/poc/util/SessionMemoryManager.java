package com.responsive.chatbot.poc.util;

import static dev.langchain4j.data.message.SystemMessage.systemMessage;

import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.langchain4j.store.memory.chat.InMemoryChatMemoryStore;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class SessionMemoryManager implements ChatMemoryProvider {
  private final ChatMemoryStore memoryStore = new InMemoryChatMemoryStore();
  private final Map<String, ChatMemory> cache = new ConcurrentHashMap<>();

  /**
   * Returns the conversation memory associated with the supplied session identifier, creating it if
   * needed.
   */
  @Override
  public ChatMemory get(Object memoryId) {
    return cache.computeIfAbsent(
        memoryId.toString(),
        id -> {
          MessageWindowChatMemory memory =
              MessageWindowChatMemory.builder()
                  .id(id)
                  .maxMessages(20)
                  .chatMemoryStore(memoryStore)
                  .build();

          // Only inject system message on first creation
          memory.add(
              systemMessage(
                  "You are a helpful assistant that remembers facts told by the user like their name or workplace. "
                      + "Use full conversation history to answer the most recent query."));

          return memory;
        });
  }
}
