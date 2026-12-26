package com.responsive.chatbot.poc.model;

import java.io.Serializable;

/** A retrieved passage with its stored provenance and optional search scores. */
public record RetrievedChunk(
    String id,
    String content,
    String source,
    Integer pageNumber,
    long chunkIndex,
    long clusterId,
    Double denseScore,
    Double keywordScore,
    Double fusionScore)
    implements Serializable {

  /** Combines the branch scores and reciprocal rank fusion score for this passage. */
  public RetrievedChunk withScores(Double dense, Double keyword, double fusion) {
    return new RetrievedChunk(
        id, content, source, pageNumber, chunkIndex, clusterId, dense, keyword, fusion);
  }
}
