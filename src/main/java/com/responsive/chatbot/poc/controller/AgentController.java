package com.responsive.chatbot.poc.controller;

import com.responsive.chatbot.poc.model.UserQuery;
import com.responsive.chatbot.poc.service.GraphExecutorService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class AgentController {
  public static final String CONVERSATION_HEADER = "X-Conversation-Id";
  private final GraphExecutorService graphExecutor;

  /** Creates the session-aware chat endpoint. */
  public AgentController(GraphExecutorService graphExecutor) {
    this.graphExecutor = graphExecutor;
  }

  /** Returns a chat response and the conversation ID for subsequent turns. */
  @PostMapping("/chat")
  public ResponseEntity<String> getMatches(
      @RequestBody UserQuery query,
      @RequestHeader(value = CONVERSATION_HEADER, required = false) UUID conversationId) {
    if (query.query == null || query.query.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question is required");
    }
    UUID id = conversationId == null ? UUID.randomUUID() : conversationId;
    return ResponseEntity.ok()
        .header(CONVERSATION_HEADER, id.toString())
        .body(graphExecutor.runGraph(query.query, id.toString()));
  }
}
