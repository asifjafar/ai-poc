package com.responsive.chatbot.poc.model;

import java.io.Serializable;

/** The outcome, output text and optional resolved user ID of a tool execution. */
public record ToolResult(Status status, String output, String userId) implements Serializable {
  public enum Status {
    SUCCESS,
    NOT_FOUND,
    UNKNOWN_TOOL,
    FAILED
  }

  /** Creates a successful result containing the tool output. */
  public static ToolResult success(String output) {
    return new ToolResult(Status.SUCCESS, output, null);
  }

  /** Creates a successful user lookup result containing the resolved user ID. */
  public static ToolResult userFound(String userId) {
    return new ToolResult(Status.SUCCESS, userId, userId);
  }

  /** Creates a result for a lookup that found no matching data. */
  public static ToolResult notFound(String output) {
    return new ToolResult(Status.NOT_FOUND, output, null);
  }

  /** Creates a failed result with a user-facing error message. */
  public static ToolResult failed(String output) {
    return new ToolResult(Status.FAILED, output, null);
  }

  /** Creates an outcome for an unregistered tool name. */
  public static ToolResult unknownTool(String name) {
    return new ToolResult(Status.UNKNOWN_TOOL, "Tool not found: " + name, null);
  }
}
