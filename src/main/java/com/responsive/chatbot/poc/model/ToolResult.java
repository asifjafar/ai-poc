package com.responsive.chatbot.poc.model;

import java.io.Serializable;

public record ToolResult(Status status, String output, String userId) implements Serializable {
  public enum Status {
    SUCCESS,
    NOT_FOUND,
    UNKNOWN_TOOL,
    FAILED
  }

  public static ToolResult success(String output) {
    return new ToolResult(Status.SUCCESS, output, null);
  }

  public static ToolResult userFound(String userId) {
    return new ToolResult(Status.SUCCESS, userId, userId);
  }

  public static ToolResult notFound(String output) {
    return new ToolResult(Status.NOT_FOUND, output, null);
  }

  public static ToolResult failed(String output) {
    return new ToolResult(Status.FAILED, output, null);
  }

  public static ToolResult unknownTool(String name) {
    return new ToolResult(Status.UNKNOWN_TOOL, "Tool not found: " + name, null);
  }
}
