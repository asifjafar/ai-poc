package com.responsive.chatbot.poc.controller;

import com.responsive.chatbot.poc.model.UserQuery;
import com.responsive.chatbot.poc.service.ChatStreamingService;
import com.responsive.chatbot.poc.service.GraphExecutorService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
public class AgentController {
  public static final String CONVERSATION_HEADER = "X-Conversation-Id";
  private final GraphExecutorService graphExecutor;
  private final ChatStreamingService streaming;

  /** Creates the session-aware chat endpoint. */
  public AgentController(GraphExecutorService graphExecutor, ChatStreamingService streaming) {
    this.graphExecutor = graphExecutor;
    this.streaming = streaming;
  }

  /** Returns a chat response and the conversation ID for subsequent turns. */
  @PostMapping("/chat")
  public ResponseEntity<String> getMatches(
      @RequestBody UserQuery query,
      @RequestHeader(value = CONVERSATION_HEADER, required = false) UUID conversationId) {
    UUID id = conversation(query, conversationId);
    return ResponseEntity.ok()
        .header(CONVERSATION_HEADER, id.toString())
        .body(graphExecutor.runGraph(query.query, id.toString()));
  }

  /** Streams live graph progress and the terminal answer using the same conversation header. */
  @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> stream(
      @RequestBody UserQuery query,
      @RequestHeader(value = CONVERSATION_HEADER, required = false) UUID conversationId) {
    UUID id = conversation(query, conversationId);
    return ResponseEntity.ok()
        .header(CONVERSATION_HEADER, id.toString())
        .header("Cache-Control", "no-cache")
        .header("X-Accel-Buffering", "no")
        .contentType(MediaType.TEXT_EVENT_STREAM)
        .body(streaming.start(query.query, id));
  }

  private UUID conversation(UserQuery query, UUID conversationId) {
    if (query == null || query.query == null || query.query.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question is required");
    }
    return conversationId == null ? UUID.randomUUID() : conversationId;
  }
}
