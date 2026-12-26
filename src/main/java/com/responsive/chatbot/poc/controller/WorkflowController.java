package com.responsive.chatbot.poc.controller;

import static com.responsive.chatbot.poc.controller.AgentController.CONVERSATION_HEADER;

import com.responsive.chatbot.poc.model.ApprovalRequest;
import com.responsive.chatbot.poc.model.UserQuery;
import com.responsive.chatbot.poc.model.WorkflowRun;
import com.responsive.chatbot.poc.service.WorkflowService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workflows")
public class WorkflowController {
  private final WorkflowService workflows;

  /** Creates the checkpointed workflow API. */
  public WorkflowController(WorkflowService workflows) {
    this.workflows = workflows;
  }

  /** Starts a new workflow which pauses before each tool invocation. */
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public WorkflowRun start(
      @RequestBody UserQuery query,
      @RequestHeader(value = CONVERSATION_HEADER, required = false) UUID conversationId) {
    return workflows.start(
        query.query, conversationId == null ? UUID.randomUUID() : conversationId);
  }

  /** Returns the latest checkpoint and current approval status. */
  @GetMapping("/{id}")
  public WorkflowRun get(
      @PathVariable UUID id, @RequestHeader(CONVERSATION_HEADER) UUID conversationId) {
    return workflows.get(id, conversationId);
  }

  /** Applies the review decision to the exact pending checkpoint. */
  @PostMapping("/{id}/decision")
  public WorkflowRun decide(
      @PathVariable UUID id,
      @RequestHeader(CONVERSATION_HEADER) UUID conversationId,
      @RequestBody ApprovalRequest request) {
    return workflows.decide(id, conversationId, request);
  }
}
