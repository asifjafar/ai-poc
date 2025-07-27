package com.responsive.chatbot.poc.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bsc.langgraph4j.state.AgentState;
import org.bsc.langgraph4j.state.Channel;
import org.bsc.langgraph4j.state.Channels;

public class SimpleState extends AgentState {
  public static final String MESSAGES_KEY = "messages";
  public static final String MEMORY_ID = "memoryId";

  // MESSAGES_KEY will hold a list of strings, and new messages will be appended.
  public static final Map<String, Channel<?>> SCHEMA =
      Map.of(
          MESSAGES_KEY, Channels.appender(ArrayList::new),
          MEMORY_ID, Channels.base((prev, next) -> next));

  public SimpleState(Map<String, Object> initData) {
    super(initData);
  }

  public List<String> messages() {
    return this.<List<String>>value(MESSAGES_KEY).orElse(List.of());
  }

  public Optional<String> memoryId() {
    return this.value(MEMORY_ID);
  }
}
