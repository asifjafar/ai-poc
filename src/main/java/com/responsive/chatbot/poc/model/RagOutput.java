package com.responsive.chatbot.poc.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Response types for structured retrieval, generation and grounding model calls. */
public final class RagOutput {
  private RagOutput() {}

  /** Initial adaptive retrieval strategy and its focused queries. */
  public record StrategySelection(
      @JsonProperty(required = true) RagState.Strategy strategy,
      @JsonProperty(required = true) List<String> queries) {}

  /** Relevant evidence IDs and whether existing evidence covers the question. */
  public record RelevanceGrade(
      @JsonProperty(required = true) List<Integer> relevant,
      @JsonProperty(required = true) Boolean sufficient,
      @JsonProperty(required = true) String gap) {}

  /** Alternative search query for the missing information. */
  public record QueryRewrite(@JsonProperty(required = true) String query) {}

  /** Synthetic document-like passage used only as a dense retrieval input. */
  public record HypotheticalDocument(@JsonProperty(required = true) String document) {}

  /** Whether two standalone document queries request the same information. */
  public record CacheEquivalence(@JsonProperty(required = true) Boolean equivalent) {}

  /** Ranked passage IDs in descending order of relevance. */
  public record Ranking(@JsonProperty(required = true) List<Integer> ranking) {}

  /** Candidate answer containing evidence references. */
  public record AnswerDraft(@JsonProperty(required = true) List<CitedClaim> claims) {}

  /** The allowed grounding verdicts for an individual claim. */
  public enum Verdict {
    SUPPORTED,
    UNSUPPORTED,
    CONTRADICTED
  }

  /** Reviewer verdict for a one-based claim ID. */
  public record ClaimVerdict(
      @JsonProperty(required = true) Integer id, @JsonProperty(required = true) Verdict verdict) {}

  /** Claim grounding judgments and answer-level completeness. */
  public record GroundingReview(
      @JsonProperty(required = true) List<ClaimVerdict> verdicts,
      @JsonProperty(required = true) Boolean complete,
      @JsonProperty(required = true) String feedback) {}
}
