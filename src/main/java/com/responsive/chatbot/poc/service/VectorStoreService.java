package com.responsive.chatbot.poc.service;

import com.responsive.chatbot.poc.configuration.RetrievalSettings;
import com.responsive.chatbot.poc.model.RetrievedChunk;
import com.responsive.chatbot.poc.observability.PocMetrics;
import io.qdrant.client.ConditionFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Common;
import io.qdrant.client.grpc.JsonWithInt;
import io.qdrant.client.grpc.Points;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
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
  private final RetrievalSettings settings;
  private final PocMetrics metrics;
  private final ExecutorService denseWorkers;
  private final ExecutorService keywordWorkers;
  private final ExecutorService rerankWorkers;
  private final Map<String, CachedIndex> indexes = new ConcurrentHashMap<>();

  private record IndexSnapshot(Bm25Search index, long createdAt) {}

  private static final class CachedIndex {
    private final ReentrantLock lock = new ReentrantLock();
    private volatile IndexSnapshot snapshot;
  }

  /** Initializes retrieval with Qdrant, the embedding model and passage reranker. */
  public VectorStoreService(
      QdrantClient qdrantClient,
      EmbeddingModel embeddingModel,
      PassageReranker reranker,
      RetrievalSettings settings,
      PocMetrics metrics) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
    this.reranker = reranker;
    this.settings = settings;
    this.metrics = metrics;
    this.denseWorkers = workers("dense-retrieval", settings.branchWorkers());
    this.keywordWorkers = workers("keyword-retrieval", settings.branchWorkers());
    this.rerankWorkers = workers("passage-rerank", settings.rerankWorkers());
  }

  /** Returns ranked passages with their original source metadata and retrieval scores. */
  public List<RetrievedChunk> searchVectorStore(String userInput, String collectionName) {
    return metrics.measure(
        "app.ai.retrieval.execution",
        "hybrid",
        () -> retrieve(userInput, List.of(userInput), collectionName, Optional.empty()),
        result -> result.isEmpty() ? "empty" : "success");
  }

  /** Embeds a cache query using the existing bounded dense workers and retrieval deadline. */
  public Optional<float[]> embedCacheQuery(String question) {
    long deadline = System.nanoTime() + settings.branchTimeout().toNanos();
    var task =
        submit(
            denseWorkers,
            () -> Optional.ofNullable(embeddingModel.embed(question)),
            Optional.<float[]>empty(),
            "cache_embedding");
    try {
      return await(task, deadline, Optional.empty(), "cache_embedding");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
  }

  /** Runs bounded cluster-aware dense retrieval without keyword search or model reranking. */
  public List<RetrievedChunk> searchDense(String query, String collectionName) {
    return metrics.measure(
        "app.ai.retrieval.execution",
        "dense",
        () -> {
          long deadline = System.nanoTime() + settings.branchTimeout().toNanos();
          var task =
              submit(
                  denseWorkers,
                  () -> denseSearch(query, collectionName, "dense"),
                  List.<RetrievedChunk>of(),
                  "dense");
          try {
            var result =
                await(task, deadline, List.of(), "dense").stream().limit(CONTEXT_LIMIT).toList();
            metrics.count("app.ai.retrieval.passages", "dense", result.size());
            metrics.count("app.ai.retrieval.passages", "returned", result.size());
            return result;
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.<RetrievedChunk>of();
          }
        },
        result -> result.isEmpty() ? "empty" : "success");
  }

  /**
   * Fuses independent hybrid rankings across queries and reranks once against the original
   * question.
   */
  public List<RetrievedChunk> searchMultipleQueries(
      String question, List<String> queries, String collectionName) {
    return metrics.measure(
        "app.ai.retrieval.execution",
        "multi_query",
        () -> retrieve(question, queries, collectionName, Optional.empty()),
        result -> result.isEmpty() ? "empty" : "success");
  }

  /**
   * Retrieves real passages using an additional hypothetical-document dense branch and the original
   * hybrid query.
   */
  public List<RetrievedChunk> searchHyde(
      String question, String hypotheticalDocument, String collectionName) {
    return metrics.measure(
        "app.ai.retrieval.execution",
        "hyde",
        () ->
            retrieve(
                question, List.of(question), collectionName, Optional.of(hypotheticalDocument)),
        result -> result.isEmpty() ? "empty" : "success");
  }

  private List<RetrievedChunk> retrieve(
      String question,
      List<String> queries,
      String collectionName,
      Optional<String> hypotheticalDocument) {
    long started = System.nanoTime();
    long deadline = started + settings.branchTimeout().toNanos();
    List<Future<List<RetrievedChunk>>> denseTasks = new ArrayList<>();
    List<Future<List<Bm25Search.Match>>> keywordTasks = new ArrayList<>();
    for (String query : queries) {
      denseTasks.add(
          submit(
              denseWorkers, () -> denseSearch(query, collectionName, "dense"), List.of(), "dense"));
      keywordTasks.add(
          submit(keywordWorkers, () -> keywordSearch(query, collectionName), List.of(), "keyword"));
    }
    // The hypothetical passage is embedded only; the lexical search and reranker see real queries.
    hypotheticalDocument.ifPresent(
        document ->
            denseTasks.add(
                submit(
                    denseWorkers,
                    () -> denseSearch(document, collectionName, "hyde_dense"),
                    List.of(),
                    "hyde_dense")));
    try {
      Map<String, RetrievedChunk> chunks = new LinkedHashMap<>();
      int denseCount = 0;
      int keywordCount = 0;
      for (int queryIndex = 0; queryIndex < queries.size(); queryIndex++) {
        List<RetrievedChunk> dense =
            await(denseTasks.get(queryIndex), deadline, List.of(), "dense");
        List<Bm25Search.Match> keyword =
            await(keywordTasks.get(queryIndex), deadline, List.of(), "keyword");
        denseCount += dense.size();
        keywordCount += keyword.size();
        for (int i = 0; i < dense.size(); i++) {
          mergeRank(chunks, dense.get(i), i);
        }
        for (int i = 0; i < keyword.size(); i++) {
          var match = keyword.get(i);
          mergeRank(chunks, match.chunk().withScores(null, match.score(), 0.0), i);
        }
      }
      if (hypotheticalDocument.isPresent()) {
        List<RetrievedChunk> hyde = await(denseTasks.getLast(), deadline, List.of(), "hyde_dense");
        for (int i = 0; i < hyde.size(); i++) {
          mergeRank(chunks, hyde.get(i), i);
        }
        metrics.count("app.ai.retrieval.passages", "hyde_dense", hyde.size());
        if (hyde.isEmpty()) {
          metrics.event("app.ai.retrieval.fallbacks", "hyde_dense", "empty");
        }
        log.info("HyDE dense retrieval returned {} real passages", hyde.size());
      }
      long retrievalMs = elapsed(started);
      List<RetrievedChunk> fused =
          chunks.values().stream()
              .sorted(Comparator.comparingDouble(RetrievedChunk::fusionScore).reversed())
              .limit(RERANK_LIMIT)
              .toList();
      long rerankStarted = System.nanoTime();
      List<RetrievedChunk> ranked = fused;
      if (settings.rerankEnabled() && fused.size() > 1) {
        Future<List<RetrievedChunk>> ranking =
            submit(rerankWorkers, () -> reranker.rerank(question, fused), fused, "reranking");
        ranked =
            await(ranking, rerankStarted + settings.rerankTimeout().toNanos(), fused, "reranking");
      }
      List<RetrievedChunk> result = ranked.stream().limit(CONTEXT_LIMIT).toList();
      log.info(
          "Retrieved {} dense and {} keyword matches across {} queries in {} ms; reranking {} ms; returning {} passages from {}",
          denseCount,
          keywordCount,
          queries.size(),
          retrievalMs,
          elapsed(rerankStarted),
          result.size(),
          collectionName);
      metrics.count("app.ai.retrieval.passages", "dense", denseCount);
      metrics.count("app.ai.retrieval.passages", "keyword", keywordCount);
      metrics.count("app.ai.retrieval.passages", "returned", result.size());
      return result;
    } catch (InterruptedException e) {
      denseTasks.forEach(task -> task.cancel(true));
      keywordTasks.forEach(task -> task.cancel(true));
      Thread.currentThread().interrupt();
      log.warn("Hybrid retrieval interrupted", e);
      return List.of();
    }
  }

  private void mergeRank(Map<String, RetrievedChunk> chunks, RetrievedChunk incoming, int rank) {
    RetrievedChunk previous = chunks.get(incoming.id());
    double score = reciprocalRank(rank);
    if (previous == null) {
      chunks.put(
          incoming.id(),
          incoming.withScores(incoming.denseScore(), incoming.keywordScore(), score));
    } else {
      chunks.put(
          incoming.id(),
          previous.withScores(
              maxScore(previous.denseScore(), incoming.denseScore()),
              maxScore(previous.keywordScore(), incoming.keywordScore()),
              previous.fusionScore() + score));
    }
  }

  private static Double maxScore(Double previous, Double incoming) {
    if (previous == null) {
      return incoming;
    }
    if (incoming == null) {
      return previous;
    }
    return Math.max(previous, incoming);
  }

  private List<RetrievedChunk> denseSearch(String userInput, String collectionName, String stage)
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
      List<Points.ScoredPoint> seeds =
          qdrantClient.searchAsync(search.build(), settings.qdrantTimeout()).get();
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
      metrics.event("app.ai.retrieval.fallbacks", stage, "error");
      log.warn("Dense retrieval branch {} failed; returning no matches", stage, e);
      return List.of();
    }
  }

  private List<Bm25Search.Match> keywordSearch(String query, String collectionName)
      throws InterruptedException {
    try {
      return keywordIndex(collectionName).rank(query, KEYWORD_LIMIT);
    } catch (InterruptedException e) {
      throw e;
    } catch (Exception e) {
      metrics.event("app.ai.retrieval.fallbacks", "keyword", "error");
      log.warn("Keyword retrieval failed; continuing with dense matches", e);
      return List.of();
    }
  }

  private Bm25Search keywordIndex(String collectionName) throws Exception {
    CachedIndex cache = indexes.computeIfAbsent(collectionName, ignored -> new CachedIndex());
    IndexSnapshot snapshot = cache.snapshot;
    if (fresh(snapshot)) {
      metrics.event("app.ai.retrieval.index", "keyword", "hit");
      return snapshot.index();
    }
    cache.lock.lockInterruptibly();
    try {
      snapshot = cache.snapshot;
      if (fresh(snapshot)) {
        metrics.event("app.ai.retrieval.index", "keyword", "hit");
        return snapshot.index();
      }
      long started = System.nanoTime();
      List<RetrievedChunk> chunks = loadKeywordCorpus(collectionName);
      Bm25Search index = Bm25Search.build(chunks);
      cache.snapshot = new IndexSnapshot(index, System.nanoTime());
      metrics.event("app.ai.retrieval.index", "keyword", "built");
      log.info(
          "Built BM25 index for {} with {} passages in {} ms",
          collectionName,
          chunks.size(),
          elapsed(started));
      return index;
    } finally {
      cache.lock.unlock();
    }
  }

  private boolean fresh(IndexSnapshot snapshot) {
    return snapshot != null
        && System.nanoTime() - snapshot.createdAt() < settings.keywordIndexTtl().toNanos();
  }

  private List<RetrievedChunk> loadKeywordCorpus(String collectionName) throws Exception {
    Points.ScrollPoints.Builder scroll =
        Points.ScrollPoints.newBuilder()
            .setCollectionName(collectionName)
            .setLimit(256)
            .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true))
            .setWithVectors(Points.WithVectorsSelector.newBuilder().setEnable(false));
    Map<String, RetrievedChunk> chunks = new LinkedHashMap<>();
    Points.ScrollResponse page;
    do {
      page = qdrantClient.scrollAsync(scroll.build(), settings.qdrantTimeout()).get();
      for (Points.RetrievedPoint point : page.getResultList()) {
        RetrievedChunk chunk = readChunk(collectionName, point.getPayloadMap(), null);
        chunks.putIfAbsent(chunk.id(), chunk);
      }
      if (page.hasNextPageOffset()) {
        scroll.setOffset(page.getNextPageOffset());
      }
    } while (page.hasNextPageOffset());
    return List.copyOf(chunks.values());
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
                      .build(),
                  settings.qdrantTimeout())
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
      metrics.event("app.ai.retrieval.fallbacks", "expansion", "error");
      log.warn("Cluster expansion failed; returning initial vector matches", e);
    }
  }

  private ExecutorService workers(String name, int count) {
    return new ThreadPoolExecutor(
        count,
        count,
        0L,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(settings.queueCapacity()),
        Thread.ofPlatform().name(name + "-", 0).factory(),
        new ThreadPoolExecutor.AbortPolicy());
  }

  private <T> Future<T> submit(
      ExecutorService executor, Callable<T> task, T fallback, String stage) {
    try {
      return executor.submit(
          () -> {
            var sample = metrics.start();
            String outcome = "error";
            try {
              T result = task.call();
              outcome = Thread.currentThread().isInterrupted() ? "interrupted" : "success";
              return result;
            } finally {
              metrics.stop(sample, "app.ai.retrieval.stage", stage, outcome);
            }
          });
    } catch (RejectedExecutionException e) {
      metrics.event("app.ai.retrieval.fallbacks", stage, "rejected");
      log.warn("Retrieval {} queue is full; using fallback", stage);
      return CompletableFuture.completedFuture(fallback);
    }
  }

  private <T> T await(Future<T> task, long deadline, T fallback, String stage)
      throws InterruptedException {
    try {
      return task.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      task.cancel(true);
      metrics.event("app.ai.retrieval.fallbacks", stage, "timeout");
      log.warn("Retrieval {} timed out; using fallback", stage);
      return fallback;
    } catch (ExecutionException e) {
      metrics.event("app.ai.retrieval.fallbacks", stage, "error");
      log.warn("Retrieval {} failed; using fallback", stage, e);
      return fallback;
    } catch (InterruptedException e) {
      task.cancel(true);
      throw e;
    }
  }

  private static long elapsed(long started) {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
  }

  /** Stops the bounded retrieval and reranking workers when the application closes. */
  @PreDestroy
  public void shutdown() {
    denseWorkers.shutdownNow();
    keywordWorkers.shutdownNow();
    rerankWorkers.shutdownNow();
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
