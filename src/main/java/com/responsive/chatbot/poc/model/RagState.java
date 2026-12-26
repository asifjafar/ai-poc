package com.responsive.chatbot.poc.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bsc.langgraph4j.state.AgentState;
import org.bsc.langgraph4j.state.Channel;
import org.bsc.langgraph4j.state.Channels;

/** State owned by a single document question's retrieval workflow. */
public class RagState extends AgentState {
  public static final String QUESTION = "question";
  public static final String COLLECTION = "collection";
  public static final String SEARCH_QUERY = "searchQuery";
  public static final String ATTEMPTED_QUERIES = "attemptedQueries";
  public static final String CANDIDATES = "candidates";
  public static final String EVIDENCE = "evidence";
  public static final String GAP = "gap";
  public static final String DECISION = "decision";
  public static final String RESULT = "result";

  public enum Decision {
    GENERATE,
    REWRITE,
    STOP
  }

  public static final Map<String, Channel<?>> SCHEMA =
      Map.of(
          QUESTION, Channels.base((prev, next) -> next),
          COLLECTION, Channels.base((prev, next) -> next),
          SEARCH_QUERY, Channels.base((prev, next) -> next),
          ATTEMPTED_QUERIES, Channels.appender(ArrayList::new),
          CANDIDATES, Channels.base((prev, next) -> next),
          EVIDENCE, Channels.base((prev, next) -> next),
          GAP, Channels.base((prev, next) -> next),
          DECISION, Channels.base((prev, next) -> next),
          RESULT, Channels.base((prev, next) -> next));

  /** Creates the nested graph state from its channel values. */
  public RagState(Map<String, Object> values) {
    super(values);
  }

  /** Returns the original question, retained across query rewrites. */
  public String question() {
    return this.<String>value(QUESTION).orElseThrow();
  }

  /** Returns the document collection selected by the application tool. */
  public String collection() {
    return this.<String>value(COLLECTION).orElseThrow();
  }

  /** Returns the query to use for the next retrieval. */
  public String searchQuery() {
    return this.<String>value(SEARCH_QUERY).orElseThrow();
  }

  /** Returns the previously executed retrieval queries. */
  public List<String> attemptedQueries() {
    return this.<List<String>>value(ATTEMPTED_QUERIES).orElse(List.of());
  }

  /** Returns the passages available for relevance evaluation. */
  public List<RetrievedChunk> candidates() {
    return this.<List<RetrievedChunk>>value(CANDIDATES).orElse(List.of());
  }

  /** Returns the passages selected by the relevance evaluator. */
  public List<RetrievedChunk> evidence() {
    return this.<List<RetrievedChunk>>value(EVIDENCE).orElse(List.of());
  }

  /** Returns the remaining information gap identified by evaluation. */
  public String gap() {
    return this.<String>value(GAP).orElse("");
  }

  /** Returns the routing decision after evaluation or rewriting. */
  public Decision decision() {
    return this.<Decision>value(DECISION).orElseThrow();
  }

  /** Returns the terminal result produced by answer generation or abstention. */
  public ToolResult result() {
    return this.<ToolResult>value(RESULT).orElseThrow();
  }
}
