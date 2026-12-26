package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.model.RetrievedChunk;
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

  /** Initializes retrieval with Qdrant, the embedding model and passage reranker. */
  public VectorStoreService(
      QdrantClient qdrantClient, EmbeddingModel embeddingModel, PassageReranker reranker) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
    this.reranker = reranker;
  }

  /** Returns ranked passages with their original source metadata and retrieval scores. */
  public List<RetrievedChunk> searchVectorStore(String userInput, String collectionName) {
    try {
      List<RetrievedChunk> dense = denseSearch(userInput, collectionName);
      List<Bm25Search.Match> keyword = keywordSearch(userInput, collectionName);
      Map<String, RetrievedChunk> chunks = new LinkedHashMap<>();
      Map<String, Double> scores = new LinkedHashMap<>();
      for (int i = 0; i < dense.size(); i++) {
        RetrievedChunk chunk = dense.get(i);
        double score = reciprocalRank(i);
        scores.put(chunk.id(), score);
        chunks.put(chunk.id(), chunk.withScores(chunk.denseScore(), null, score));
      }
      for (int i = 0; i < keyword.size(); i++) {
        var match = keyword.get(i);
        RetrievedChunk chunk = chunks.getOrDefault(match.chunk().id(), match.chunk());
        double score = scores.merge(chunk.id(), reciprocalRank(i), Double::sum);
        chunks.put(chunk.id(), chunk.withScores(chunk.denseScore(), match.score(), score));
      }
      List<RetrievedChunk> fused =
          chunks.values().stream()
              .sorted(Comparator.comparingDouble(RetrievedChunk::fusionScore).reversed())
              .limit(RERANK_LIMIT)
              .toList();
      List<RetrievedChunk> result =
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

  private List<RetrievedChunk> denseSearch(String userInput, String collectionName)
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
      Map<String, RetrievedChunk> chunks = new LinkedHashMap<>();
      Set<Long> clusters = new LinkedHashSet<>();
      for (Points.ScoredPoint seed : seeds) {
        RetrievedChunk chunk =
            readChunk(collectionName, seed.getPayloadMap(), (double) seed.getScore());
        chunks.putIfAbsent(chunk.id(), chunk);
        if (chunk.clusterId() > 0) {
          clusters.add(chunk.clusterId());
        }
      }
      if (!clusters.isEmpty()) {
        expand(search, seeds, clusters, chunks);
      }
      return List.copyOf(chunks.values());
    } catch (InterruptedException e) {
      throw e;
    } catch (Exception e) {
      log.warn("Dense retrieval failed; continuing with keyword search", e);
      return List.of();
    }
  }

  private List<Bm25Search.Match> keywordSearch(String query, String collectionName)
      throws InterruptedException {
    Points.ScrollPoints.Builder scroll =
        Points.ScrollPoints.newBuilder()
            .setCollectionName(collectionName)
            .setLimit(256)
            .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true))
            .setWithVectors(Points.WithVectorsSelector.newBuilder().setEnable(false));
    Map<String, RetrievedChunk> chunks = new LinkedHashMap<>();
    try {
      Points.ScrollResponse page;
      do {
        page = qdrantClient.scrollAsync(scroll.build()).get();
        for (Points.RetrievedPoint point : page.getResultList()) {
          RetrievedChunk chunk = readChunk(collectionName, point.getPayloadMap(), null);
          chunks.putIfAbsent(chunk.id(), chunk);
        }
        if (page.hasNextPageOffset()) {
          scroll.setOffset(page.getNextPageOffset());
        }
      } while (page.hasNextPageOffset());
      return Bm25Search.rank(query, List.copyOf(chunks.values()), KEYWORD_LIMIT);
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
      Map<String, RetrievedChunk> chunks)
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
        RetrievedChunk chunk =
            readChunk(
                search.getCollectionName(),
                candidate.getPayloadMap(),
                (double) candidate.getScore());
        chunks.putIfAbsent(chunk.id(), chunk);
        if (chunks.size() >= targetSize) {
          break;
        }
      }
    } catch (ExecutionException e) {
      log.warn("Cluster expansion failed; returning initial vector matches", e);
    }
  }

  private static double reciprocalRank(int index) {
    return 1.0 / (RRF_K + index + 1);
  }

  private static RetrievedChunk readChunk(
      String collection, Map<String, JsonWithInt.Value> payload, Double denseScore) {
    String source = payload.get("source").getStringValue();
    String content = payload.get("chunk").getStringValue();
    long index = payload.get("chunk_index").getIntegerValue();
    long cluster = payload.get("cluster_id").getIntegerValue();
    Integer page =
        payload.containsKey("page_number")
            ? Math.toIntExact(payload.get("page_number").getIntegerValue())
            : null;
    if (source.isBlank() || content.isBlank() || index < 1 || (page != null && page < 1)) {
      throw new IllegalArgumentException("Invalid source payload in " + collection);
    }
    return new RetrievedChunk(
        collection + ":" + index, content, source, page, index, cluster, denseScore, null, null);
  }
}
