package com.responsive.chatbot.poc.service;

import io.qdrant.client.ConditionFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Common;
import io.qdrant.client.grpc.JsonWithInt;
import io.qdrant.client.grpc.Points;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

@Service
public class VectorStoreService {
  private static final Logger log = LoggerFactory.getLogger(VectorStoreService.class);
  private static final int SEED_LIMIT = 5;
  private static final int EXPANSION_LIMIT = 3;
  private static final int KEYWORD_LIMIT = 8;
  private static final int RERANK_LIMIT = 12;
  private static final int CONTEXT_LIMIT = 8;
  private static final int RRF_K = 60;
  private static final double MAX_SCORE_DROP = 0.15;
  private final QdrantClient qdrantClient;
  private final EmbeddingModel embeddingModel;
  private final PassageReranker reranker;

  /** Initializes retrieval with the Qdrant client, embedding model and passage reranker. */
  public VectorStoreService(
      QdrantClient qdrantClient, EmbeddingModel embeddingModel, PassageReranker reranker) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
    this.reranker = reranker;
  }

  /**
   * Combines semantic and keyword retrieval, fuses their ranks and reranks the selected passages.
   */
  public List<String> searchVectorStore(String userInput, String collectionName) {
    try {
      List<String> dense = denseSearch(userInput, collectionName);
      List<String> keyword = keywordSearch(userInput, collectionName);

      Map<String, Double> scores = new LinkedHashMap<>();
      addRanks(scores, dense);
      addRanks(scores, keyword);
      List<String> fused =
          scores.entrySet().stream()
              .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
              .limit(RERANK_LIMIT)
              .map(Map.Entry::getKey)
              .toList();

      List<String> result =
          reranker.rerank(userInput, fused).stream().limit(CONTEXT_LIMIT).toList();
      log.info(
          "Retrieved {} dense and {} keyword matches; returning {} passages from {}",
          dense.size(),
          keyword.size(),
          result.size(),
          collectionName);
      return result;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.warn("Hybrid retrieval interrupted", e);
      return List.of();
    }
  }

  private List<String> denseSearch(String userInput, String collectionName)
      throws InterruptedException {
    try {
      float[] queryEmbedding = embeddingModel.embed(userInput);
      List<Float> vector = new ArrayList<>(queryEmbedding.length);
      for (float value : queryEmbedding) {
        vector.add(value);
      }
      Points.SearchPoints.Builder search =
          Points.SearchPoints.newBuilder()
              .setCollectionName(collectionName)
              .setLimit(SEED_LIMIT)
              .addAllVector(vector)
              .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true));

      List<Points.ScoredPoint> seeds = qdrantClient.searchAsync(search.build()).get();
      Set<String> chunks = new LinkedHashSet<>();
      Set<Long> clusters = new LinkedHashSet<>();
      for (Points.ScoredPoint seed : seeds) {
        addChunk(chunks, seed.getPayloadMap());
        JsonWithInt.Value cluster = seed.getPayloadMap().get("cluster_id");
        if (cluster != null && cluster.hasIntegerValue() && cluster.getIntegerValue() > 0) {
          clusters.add(cluster.getIntegerValue());
        }
      }
      if (!clusters.isEmpty()) {
        expand(search, seeds, clusters, chunks);
      }
      return List.copyOf(chunks);
    } catch (InterruptedException e) {
      throw e;
    } catch (Exception e) {
      log.warn("Dense retrieval failed; continuing with keyword search", e);
      return List.of();
    }
  }

  private List<String> keywordSearch(String query, String collectionName)
      throws InterruptedException {
    // These are small, immutable POC corpora. Read every page for accurate corpus-wide IDF.
    Points.ScrollPoints.Builder scroll =
        Points.ScrollPoints.newBuilder()
            .setCollectionName(collectionName)
            .setLimit(256)
            .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true))
            .setWithVectors(Points.WithVectorsSelector.newBuilder().setEnable(false));
    Set<String> chunks = new LinkedHashSet<>();
    try {
      Points.ScrollResponse page;
      do {
        page = qdrantClient.scrollAsync(scroll.build()).get();
        for (Points.RetrievedPoint point : page.getResultList()) {
          addChunk(chunks, point.getPayloadMap());
        }
        if (page.hasNextPageOffset()) {
          scroll.setOffset(page.getNextPageOffset());
        }
      } while (page.hasNextPageOffset());
      return Bm25Search.rank(query, new ArrayList<>(chunks), KEYWORD_LIMIT);
    } catch (InterruptedException e) {
      throw e;
    } catch (Exception e) {
      log.warn("Keyword retrieval failed; continuing with dense matches", e);
      return List.of();
    }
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
                          Common.Filter.newBuilder()
                              .addMust(
                                  ConditionFactory.matchValues(
                                      "cluster_id", List.copyOf(clusters))))
                      .build())
              .get();
      for (Points.ScoredPoint candidate : candidates) {
        addChunk(chunks, candidate.getPayloadMap());
        if (chunks.size() >= targetSize) {
          break;
        }
      }
    } catch (ExecutionException e) {
      log.warn("Cluster expansion failed; returning initial vector matches", e);
    }
  }

  private static void addRanks(Map<String, Double> scores, List<String> ranked) {
    for (int i = 0; i < ranked.size(); i++) {
      scores.merge(ranked.get(i), 1.0 / (RRF_K + i + 1), Double::sum);
    }
  }

  private static void addChunk(Set<String> chunks, Map<String, JsonWithInt.Value> payload) {
    JsonWithInt.Value chunk = payload.get("chunk");
    if (chunk != null && !chunk.getStringValue().isBlank()) {
      chunks.add(chunk.getStringValue());
    }
  }
}
