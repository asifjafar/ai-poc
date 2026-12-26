package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.ConversationMessage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;

/** Coordinates conversation snapshots and completed turns across chat and approval workflows. */
@Service
public class ConversationMemory {
  private static final int MAX_CONTEXT_CHARS = 4000;
  private static final int MAX_MESSAGE_CHARS = 1000;
  private final ChatMemory memory;
  private final ReentrantLock[] locks = new ReentrantLock[64];

  /** Initializes conversation operations backed by Spring AI memory. */
  public ConversationMemory(ChatMemory memory) {
    this.memory = memory;
    Arrays.setAll(locks, ignored -> new ReentrantLock());
  }

  /** Executes one atomic conversation operation under a process-local lock. */
  public <T> T locked(UUID id, Supplier<T> operation) {
    var lock = locks[Math.floorMod(id.hashCode(), locks.length)];
    lock.lock();
    try {
      return operation.get();
    } finally {
      lock.unlock();
    }
  }

  /** Acquires the same conversation lock but allows a waiting stream to be cancelled. */
  public <T> T lockedInterruptibly(UUID id, Supplier<T> operation) {
    var lock = locks[Math.floorMod(id.hashCode(), locks.length)];
    try {
      lock.lockInterruptibly();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new CancellationException("Conversation wait interrupted");
    }
    try {
      return operation.get();
    } finally {
      lock.unlock();
    }
  }

  /** Returns an immutable snapshot of the conversation's recent messages. */
  public List<ConversationMessage> snapshot(UUID id) {
    return locked(
        id,
        () -> {
          List<ConversationMessage> messages =
              memory.get(id.toString()).stream().map(ConversationMessage::from).toList();
          List<ConversationMessage> recent = new ArrayList<>();
          int remaining = MAX_CONTEXT_CHARS;
          // Include complete recent exchanges, truncating previews while retaining the stored full
          // text.
          for (int i = messages.size() - 2; i >= 0 && remaining > 0; i -= 2) {
            ConversationMessage user = preview(messages.get(i));
            ConversationMessage assistant = preview(messages.get(i + 1));
            int cost = user.text().length() + assistant.text().length();
            if (cost > remaining) {
              break;
            }
            recent.addFirst(assistant);
            recent.addFirst(user);
            remaining -= cost;
          }
          return List.copyOf(recent);
        });
  }

  private static ConversationMessage preview(ConversationMessage message) {
    String text = message.text();
    if (text.length() <= MAX_MESSAGE_CHARS) {
      return message;
    }
    return new ConversationMessage(message.role(), text.substring(0, MAX_MESSAGE_CHARS - 1) + "…");
  }

  /** Records only the original question and final completed answer. */
  public void record(UUID id, String question, String answer) {
    locked(
        id,
        () -> {
          memory.add(
              id.toString(), List.of(new UserMessage(question), new AssistantMessage(answer)));
          return null;
        });
  }
}
