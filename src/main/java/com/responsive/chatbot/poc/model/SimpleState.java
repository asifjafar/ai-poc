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
  public static final String CONVERSATION_HISTORY = "conversationHistory";
  public static final String MEMORY_ID = "memoryId";
  public static final String PENDING_TOOL = "pendingTool";
  public static final String PENDING_BATCH = "pendingBatch";
  public static final String TOOL_HISTORY = "toolHistory";
  public static final String STATUS = "status";
  public static final String APPROVAL = "approval";
  public static final String FINAL_RESPONSE = "finalResponse";
  public static final int MAX_TOOL_CALLS = 4;

  public enum Status {
    ROUTE,
    EXECUTE,
    PARALLEL,
    COMPLETE,
    FAILED,
    REJECTED
  }

  /** Records the numbered tool invocation and its outcome. */
  public record ToolExecution(int step, ToolCall call, ToolResult result) implements Serializable {}

  // Replace current workflow values and append completed tool invocations.
  public static final Map<String, Channel<?>> SCHEMA =
      Map.of(
          QUERY, Channels.base((prev, next) -> next),
          MEMORY_ID, Channels.base((prev, next) -> next),
          PENDING_TOOL, Channels.base((prev, next) -> next),
          PENDING_BATCH, Channels.base((prev, next) -> next),
          TOOL_HISTORY, Channels.appender(ArrayList::new),
          STATUS, Channels.base((prev, next) -> next),
          FINAL_RESPONSE, Channels.base((prev, next) -> next),
          APPROVAL, Channels.base((prev, next) -> next),
          CONVERSATION_HISTORY, Channels.base((prev, next) -> next));

  /** Creates graph state from the supplied channel values. */
  public SimpleState(Map<String, Object> initData) {
    super(initData);
  }

  /** Creates the initial graph input for a question and session. */
  public static Map<String, Object> input(String query, String memoryId) {
    return input(query, memoryId, List.of());
  }

  /** Creates initial graph state with the conversation snapshot for this turn. */
  public static Map<String, Object> input(
      String query, String memoryId, List<ConversationMessage> history) {
    return Map.of(
        QUERY,
        query,
        MEMORY_ID,
        memoryId,
        STATUS,
        Status.ROUTE,
        CONVERSATION_HISTORY,
        List.copyOf(history));
  }

  /** Returns the conversation context captured when this turn started. */
  public List<ConversationMessage> conversationHistory() {
    return this.<List<ConversationMessage>>value(CONVERSATION_HISTORY).orElse(List.of());
  }

  /** Returns the original user question. */
  public String query() {
    return this.<String>value(QUERY).orElseThrow();
  }

  /** Returns the application session identifier. */
  public String memoryId() {
    return this.<String>value(MEMORY_ID).orElseThrow();
  }

  /** Returns the tool request awaiting execution. */
  public ToolCall pendingTool() {
    return this.<ToolCall>value(PENDING_TOOL).orElseThrow();
  }

  /** Returns the independent tool requests selected for the current parallel round. */
  public List<ToolCall> pendingBatch() {
    return this.<List<ToolCall>>value(PENDING_BATCH).orElse(List.of());
  }

  /** Returns the ordered history of completed tool invocations. */
  public List<ToolExecution> toolHistory() {
    return this.<List<ToolExecution>>value(TOOL_HISTORY).orElse(List.of());
  }

  /** Returns the current workflow status. */
  public Status status() {
    return this.<Status>value(STATUS).orElseThrow();
  }

  /** Returns the terminal response when one has been set. */
  public Optional<String> finalResponse() {
    return this.value(FINAL_RESPONSE);
  }
}
