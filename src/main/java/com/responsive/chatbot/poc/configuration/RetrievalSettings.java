package com.responsive.chatbot.poc.configuration;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configurable concurrency, freshness and latency limits for hybrid retrieval. */
@ConfigurationProperties("app.retrieval")
public record RetrievalSettings(
    @DefaultValue("20s") Duration branchTimeout,
    @DefaultValue("5s") Duration qdrantTimeout,
    @DefaultValue("5m") Duration keywordIndexTtl,
    @DefaultValue("45s") Duration rerankTimeout,
    @DefaultValue("2") int branchWorkers,
    @DefaultValue("1") int rerankWorkers,
    @DefaultValue("16") int queueCapacity,
    @DefaultValue("true") boolean rerankEnabled) {

  /** Validates settings before creating worker pools. */
  public RetrievalSettings {
    if (branchTimeout.isZero()
        || branchTimeout.isNegative()
        || qdrantTimeout.isZero()
        || qdrantTimeout.isNegative()
        || keywordIndexTtl.isZero()
        || keywordIndexTtl.isNegative()
        || rerankTimeout.isZero()
        || rerankTimeout.isNegative()
        || branchWorkers < 1
        || rerankWorkers < 1
        || queueCapacity < 1) {
      throw new IllegalArgumentException("Retrieval durations and worker limits must be positive");
    }
  }
}
