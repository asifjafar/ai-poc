package com.responsive.chatbot.poc.service;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import io.qdrant.client.ConditionFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.JsonWithInt;
import io.qdrant.client.grpc.Points;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class VectorStoreService {
  private static final Logger log = LoggerFactory.getLogger(VectorStoreService.class);
  private static final int SEED_LIMIT = 5;
  private static final int EXPANSION_LIMIT = 3;
  private static final double MAX_SCORE_DROP = 0.15;
  private final QdrantClient qdrantClient;
  private final OllamaEmbeddingModel embeddingModel;

  public VectorStoreService(QdrantClient qdrantClient, OllamaEmbeddingModel embeddingModel) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
  }

  public List<String> searchVectorStore(String userInput, String collectionName) {
    try {
      Embedding queryEmbedding = embeddingModel.embed(userInput).content();
      Points.SearchPoints.Builder search =
          Points.SearchPoints.newBuilder()
              .setCollectionName(collectionName)
              .setLimit(SEED_LIMIT)
              .addAllVector(queryEmbedding.vectorAsList())
              .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true));

      List<Points.ScoredPoint> seeds = qdrantClient.searchAsync(search.build()).get();
      Set<String> chunks = new LinkedHashSet<>();
      Set<Long> clusters = new LinkedHashSet<>();
      for (Points.ScoredPoint seed : seeds) {
        addChunk(chunks, seed);
        JsonWithInt.Value cluster = seed.getPayloadMap().get("cluster_id");
        if (cluster != null && cluster.hasIntegerValue() && cluster.getIntegerValue() > 0) {
          clusters.add(cluster.getIntegerValue());
        }
      }
      if (!clusters.isEmpty()) {
        expand(search, seeds, clusters, chunks);
      }
      log.info("Retrieved {} unique chunks from {}", chunks.size(), collectionName);
      return List.copyOf(chunks);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.warn("Vector retrieval interrupted", e);
    } catch (Exception e) {
      log.error("Vector retrieval failed", e);
    }
    return List.of();
  }

  private void expand(
      Points.SearchPoints.Builder search,
      List<Points.ScoredPoint> seeds,
      Set<Long> clusters,
      Set<String> chunks)
      throws InterruptedException {
    int targetSize = chunks.size() + EXPANSION_LIMIT;
    try {
      List<Points.ScoredPoint> candidates =
          qdrantClient
              .searchAsync(
                  search
                      .setLimit(SEED_LIMIT + EXPANSION_LIMIT)
                      .setScoreThreshold((float) (seeds.getFirst().getScore() - MAX_SCORE_DROP))
                      .setFilter(
                          Points.Filter.newBuilder()
                              .addMust(
                                  ConditionFactory.matchValues(
                                      "cluster_id", List.copyOf(clusters))))
                      .build())
              .get();
      for (Points.ScoredPoint candidate : candidates) {
        addChunk(chunks, candidate);
        if (chunks.size() >= targetSize) {
          break;
        }
      }
    } catch (ExecutionException e) {
      log.warn("Cluster expansion failed; returning initial vector matches", e);
    }
  }

  private static void addChunk(Set<String> chunks, Points.ScoredPoint point) {
    JsonWithInt.Value chunk = point.getPayloadMap().get("chunk");
    if (chunk != null && !chunk.getStringValue().isBlank()) {
      chunks.add(chunk.getStringValue());
    }
  }
}
