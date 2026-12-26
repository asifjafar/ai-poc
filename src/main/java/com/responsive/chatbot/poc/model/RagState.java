package com.responsive.chatbot.poc.model;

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
  public static final String STRATEGY = "strategy";
  public static final String SUBQUERIES = "subqueries";
  public static final String HYPOTHETICAL_DOCUMENT = "hypotheticalDocument";
  public static final String ATTEMPTS = "attempts";
  public static final String ATTEMPTED_QUERIES = "attemptedQueries";
  public static final String CANDIDATES = "candidates";
  public static final String EVIDENCE = "evidence";
  public static final String GAP = "gap";
  public static final String DECISION = "decision";
  public static final String RESULT = "result";
  public static final String DRAFT = "draft";
  public static final String GENERATION_ATTEMPTS = "generationAttempts";
  public static final String FEEDBACK = "feedback";

  public enum Strategy {
    DENSE,
    HYBRID,
    MULTI_QUERY,
    HYDE
  }

  public enum Decision {
    GENERATE,
    VERIFY,
    ESCALATE,
    REWRITE,
    STOP
  }

  public static final Map<String, Channel<?>> SCHEMA =
      Map.ofEntries(
          Map.entry(QUESTION, Channels.base((prev, next) -> next)),
          Map.entry(COLLECTION, Channels.base((prev, next) -> next)),
          Map.entry(SEARCH_QUERY, Channels.base((prev, next) -> next)),
          Map.entry(STRATEGY, Channels.base((prev, next) -> next)),
          Map.entry(SUBQUERIES, Channels.base((prev, next) -> next)),
          Map.entry(HYPOTHETICAL_DOCUMENT, Channels.base((prev, next) -> next)),
          Map.entry(ATTEMPTS, Channels.base((prev, next) -> next)),
          Map.entry(ATTEMPTED_QUERIES, Channels.base((prev, next) -> next)),
          Map.entry(CANDIDATES, Channels.base((prev, next) -> next)),
          Map.entry(EVIDENCE, Channels.base((prev, next) -> next)),
          Map.entry(GAP, Channels.base((prev, next) -> next)),
          Map.entry(DECISION, Channels.base((prev, next) -> next)),
          Map.entry(RESULT, Channels.base((prev, next) -> next)),
          Map.entry(DRAFT, Channels.base((prev, next) -> next)),
          Map.entry(GENERATION_ATTEMPTS, Channels.base((prev, next) -> next)),
          Map.entry(FEEDBACK, Channels.base((prev, next) -> next)));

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

  /** Returns the strategy selected for the current retrieval round. */
  public Strategy strategy() {
    return this.<Strategy>value(STRATEGY).orElseThrow();
  }

  /** Returns the focused queries selected for multi-query retrieval. */
  public List<String> subqueries() {
    return this.<List<String>>value(SUBQUERIES).orElse(List.of());
  }

  /** Returns the temporary synthetic passage used exclusively for HyDE vector retrieval. */
  public String hypotheticalDocument() {
    return this.<String>value(HYPOTHETICAL_DOCUMENT).orElseThrow();
  }

  /** Returns the number of completed retrieval rounds, independent of query count. */
  public int attempts() {
    return this.<Integer>value(ATTEMPTS).orElse(0);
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

  /** Returns the draft claims awaiting grounding verification. */
  public List<CitedClaim> draft() {
    return this.<List<CitedClaim>>value(DRAFT).orElse(List.of());
  }

  /** Returns the number of answer generation attempts in the current retrieval round. */
  public int generationAttempts() {
    return this.<Integer>value(GENERATION_ATTEMPTS).orElse(0);
  }

  /** Returns reviewer feedback used during regeneration. */
  public String feedback() {
    return this.<String>value(FEEDBACK).orElse("");
  }

  /** Returns the routing decision after evaluation, generation, verification or rewriting. */
  public Decision decision() {
    return this.<Decision>value(DECISION).orElseThrow();
  }

  /** Returns the terminal result produced by grounding verification or abstention. */
  public ToolResult result() {
    return this.<ToolResult>value(RESULT).orElseThrow();
  }
}
