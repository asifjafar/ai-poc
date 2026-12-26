package com.responsive.chatbot.poc.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.model.ConversationMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.UUID;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

/** Stores each conversation's bounded Spring AI memory in a separate local JSON file. */
@Repository
public class FileChatMemoryRepository implements ChatMemoryRepository {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final Path directory;

  /** Initializes the private memory storage directory. */
  public FileChatMemoryRepository(@Value("${app.memory.directory:./conversations}") String path)
      throws IOException {
    directory = Path.of(path);
    if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
      Files.createDirectories(
          directory,
          PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    } else {
      Files.createDirectories(directory);
    }
  }

  /** Lists conversation identifiers backed by stored memory files. */
  @Override
  public List<String> findConversationIds() {
    try (var files = Files.list(directory)) {
      return files
          .map(path -> path.getFileName().toString())
          .filter(name -> name.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.json"))
          .map(name -> name.substring(0, name.length() - 5))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Loads the previous messages for one conversation. */
  @Override
  public List<Message> findByConversationId(String conversationId) {
    Path file = file(conversationId);
    if (!Files.exists(file)) {
      return List.of();
    }
    try {
      List<ConversationMessage> messages =
          MAPPER.readValue(file.toFile(), new TypeReference<>() {});
      return messages.stream().map(ConversationMessage::toMessage).toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Atomically replaces the conversation's message window. */
  @Override
  public void saveAll(String conversationId, List<Message> messages) {
    Path target = file(conversationId);
    Path temp = null;
    try {
      temp = Files.createTempFile(directory, "memory-", ".tmp");
      MAPPER.writeValue(temp.toFile(), messages.stream().map(ConversationMessage::from).toList());
      Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      if (temp != null) {
        try {
          Files.deleteIfExists(temp);
        } catch (IOException e) {
          // The original failure, if any, remains the useful error.
        }
      }
    }
  }

  /** Deletes the stored window for the specified conversation. */
  @Override
  public void deleteByConversationId(String conversationId) {
    try {
      Files.deleteIfExists(file(conversationId));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private Path file(String id) {
    return directory.resolve(UUID.fromString(id).toString() + ".json");
  }
}
