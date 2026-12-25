package com.responsive.chatbot.poc.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bsc.langgraph4j.state.AgentState;
import org.bsc.langgraph4j.state.Channel;
import org.bsc.langgraph4j.state.Channels;

public class SimpleState extends AgentState {
  public static final String QUERY = "query";
  public static final String PROMPT = "prompt";
  public static final String MEMORY_ID = "memoryId";
  public static final String PENDING_TOOL = "pendingTool";
  public static final String TOOL_HISTORY = "toolHistory";
  public static final String STATUS = "status";
  public static final String FINAL_RESPONSE = "finalResponse";
  public static final int MAX_TOOL_CALLS = 4;

  public enum Status {
    ROUTE,
    EXECUTE,
    COMPLETE,
    FAILED
  }

  public record ToolExecution(int step, ToolCall call, ToolResult result) implements Serializable {}

  // Replace current workflow values and append completed tool invocations.
  public static final Map<String, Channel<?>> SCHEMA =
      Map.of(
          QUERY, Channels.base((prev, next) -> next),
          PROMPT, Channels.base((prev, next) -> next),
          MEMORY_ID, Channels.base((prev, next) -> next),
          PENDING_TOOL, Channels.base((prev, next) -> next),
          TOOL_HISTORY, Channels.appender(ArrayList::new),
          STATUS, Channels.base((prev, next) -> next),
          FINAL_RESPONSE, Channels.base((prev, next) -> next));

  public SimpleState(Map<String, Object> initData) {
    super(initData);
  }

  public static Map<String, Object> input(String query, String memoryId) {
    return Map.of(QUERY, query, PROMPT, query, MEMORY_ID, memoryId, STATUS, Status.ROUTE);
  }

  public String query() {
    return this.<String>value(QUERY).orElseThrow();
  }

  public String prompt() {
    return this.<String>value(PROMPT).orElseThrow();
  }

  public String memoryId() {
    return this.<String>value(MEMORY_ID).orElseThrow();
  }

  public ToolCall pendingTool() {
    return this.<ToolCall>value(PENDING_TOOL).orElseThrow();
  }

  public List<ToolExecution> toolHistory() {
    return this.<List<ToolExecution>>value(TOOL_HISTORY).orElse(List.of());
  }

  public Status status() {
    return this.<Status>value(STATUS).orElseThrow();
  }

  public Optional<String> finalResponse() {
    return this.value(FINAL_RESPONSE);
  }
}
