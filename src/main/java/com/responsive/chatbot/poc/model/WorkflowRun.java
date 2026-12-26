package com.responsive.chatbot.poc.model;

import java.util.UUID;

/** The current checkpointed workflow status and its pending approval or terminal response. */
public record WorkflowRun(
    UUID workflowId,
    UUID conversationId,
    String checkpointId,
    Status status,
    ToolCall pendingTool,
    String response,
    int completedToolCalls) {

  public enum Status {
    PENDING_APPROVAL,
    COMPLETE,
    FAILED,
    REJECTED,
    INTERRUPTED
  }
}
