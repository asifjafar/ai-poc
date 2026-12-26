package com.responsive.chatbot.poc.util;

import static com.responsive.chatbot.poc.constants.AppConstant.*;

import com.responsive.chatbot.poc.configuration.RetrievalSettings;
import com.responsive.chatbot.poc.service.DocumentProcessingStatus;
import com.responsive.chatbot.poc.service.DocumentProcessingStatus.Stage;
import com.responsive.chatbot.poc.service.RagSemanticCache;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.ValueFactory;
import io.qdrant.client.VectorsFactory;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.JsonWithInt;
import io.qdrant.client.grpc.Points;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.tribuo.DataSource;
import org.tribuo.Example;
import org.tribuo.MutableDataset;
import org.tribuo.clustering.ClusterID;
import org.tribuo.clustering.ClusteringFactory;
import org.tribuo.clustering.hdbscan.HdbscanModel;
import org.tribuo.clustering.hdbscan.HdbscanTrainer;
import org.tribuo.datasource.ListDataSource;
import org.tribuo.impl.ArrayExample;
import org.tribuo.math.distance.CosineDistance;
import org.tribuo.math.neighbour.NeighboursQueryFactory;
import org.tribuo.math.neighbour.bruteforce.NeighboursBruteForceFactory;
import org.tribuo.provenance.SimpleDataSourceProvenance;

@Service
public class DocumentUtil implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(DocumentUtil.class);

  record SourceChunk(String text, String source, Integer pageNumber) {}

  record ClusteredSegment(long id, SourceChunk chunk, float[] embedding, int clusterId) {}

  private final QdrantClient qdrantClient;
  private final SemanticChunker chunker;
  private final RagSemanticCache cache;
  private final DocumentProcessingStatus processing;
  private final RetrievalSettings retrievalSettings;

  /** Initializes document ingestion with Qdrant and the semantic chunker. */
  public DocumentUtil(
      QdrantClient qdrantClient,
      SemanticChunker chunker,
      RagSemanticCache cache,
      DocumentProcessingStatus processing,
      RetrievalSettings retrievalSettings) {
    this.qdrantClient = qdrantClient;
    this.chunker = chunker;
    this.cache = cache;
    this.processing = processing;
    this.retrievalSettings = retrievalSettings;
  }

  /** Runs ingestion after the web listener is available and keeps the status API up on failure. */
  @Override
  public void run(ApplicationArguments args) {
    try {
      uploadFileToStore();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.error("Document initialization interrupted; application APIs remain unavailable", e);
    } catch (Exception e) {
      log.error("Document initialization failed; application APIs remain unavailable", e);
    }
  }

  /** Indexes bundled documents if necessary and publishes progress throughout initialization. */
  public synchronized void uploadFileToStore()
      throws IOException, ExecutionException, InterruptedException {
    processing.start(2);
    try {
      processDocument(CLAUSE_PDF, CLAUSE_COLLECTION, true);
      processDocument(LEAVE_POLICY_TEXT, POLICY_COLLECTION, false);
      processing.ready();
    } catch (IOException | ExecutionException | InterruptedException | RuntimeException e) {
      processing.failed();
      throw e;
    }
  }

  private void processDocument(String document, String collection, boolean pdf)
      throws IOException, ExecutionException, InterruptedException {
    processing.beginDocument(document, collection);
    long existing = collectionCount(collection);
    if (existing > 0) {
      processing.completeDocument(true, existing);
      return;
    }
    processing.stage(Stage.PARSING, pdf ? 0 : 1);
    List<PDFUtil.PageText> pages;
    if (pdf) {
      pages = PDFUtil.extractPages(document, processing::progress);
    } else {
      try (var input = new ClassPathResource(document).getInputStream()) {
        pages =
            List.of(
                new PDFUtil.PageText(1, new String(input.readAllBytes(), StandardCharsets.UTF_8)));
      }
      processing.progress(1, 1);
    }
    processing.stage(Stage.SEMANTIC_CHUNKING, pages.size());
    List<SourceChunk> chunks = new ArrayList<>();
    for (int i = 0; i < pages.size(); i++) {
      var page = pages.get(i);
      for (String text : chunker.chunk(page.text())) {
        chunks.add(new SourceChunk(text, document, pdf ? page.pageNumber() : null));
      }
      processing.progress(i + 1, pages.size());
    }
    log.info("Document {} produced {} semantic chunks", document, chunks.size());
    ingest(chunks, collection);
    processing.completeDocument(false, chunks.size());
  }

  private long collectionCount(String collectionName)
      throws ExecutionException, InterruptedException {
    return qdrantClient
            .collectionExistsAsync(collectionName, retrievalSettings.qdrantTimeout())
            .get()
        ? qdrantClient.countAsync(collectionName, retrievalSettings.qdrantTimeout()).get()
        : 0;
  }

  private void ingest(List<SourceChunk> chunks, String collectionName)
      throws ExecutionException, InterruptedException {
    if (chunks.isEmpty()) {
      throw new IllegalStateException("No text to index for " + collectionName);
    }
    processing.stage(Stage.EMBEDDING, chunks.size());
    List<float[]> embeddings =
        chunker.embed(
            chunks.stream().map(SourceChunk::text).toList(),
            completed -> processing.progress(completed, chunks.size()));
    processing.stage(Stage.CLUSTERING, chunks.size());
    List<Example<ClusterID>> examples = new ArrayList<>();

    for (float[] vector : embeddings) {

      String[] names = new String[vector.length];
      double[] values = new double[vector.length];

      for (int j = 0; j < vector.length; j++) {
        names[j] = "f" + j;
        values[j] = vector[j];
      }

      Example<ClusterID> example =
          new ArrayExample<>(
              new ClusterID(ClusterID.UNASSIGNED), // placeholder cluster ID
              names,
              values);

      examples.add(example);
    }

    long classificationStarted = System.nanoTime();
    log.info(
        "Starting HDBSCAN classification for {} chunks in {}", examples.size(), collectionName);
    // HDBSCAN needs enough points to estimate density. Label 0 represents noise.
    List<Integer> labels =
        examples.size() < 3
            ? java.util.Collections.nCopies(examples.size(), 0)
            : getModel(examples).getClusterLabels();
    long clusterCount = labels.stream().filter(label -> label > 0).distinct().count();
    long noiseCount = labels.stream().filter(label -> label == 0).count();
    log.info(
        "HDBSCAN classification completed for {} in {} ms: {} clusters, {} noise chunks",
        collectionName,
        (System.nanoTime() - classificationStarted) / 1_000_000,
        clusterCount,
        noiseCount);
    List<ClusteredSegment> clusteredSegments = new ArrayList<>();
    for (int i = 0; i < chunks.size(); i++) {
      clusteredSegments.add(
          new ClusteredSegment(i + 1L, chunks.get(i), embeddings.get(i), labels.get(i)));
    }
    processing.progress(chunks.size(), chunks.size());
    processing.stage(Stage.INDEXING, chunks.size());
    cache.beginCollectionUpdate(collectionName);
    try {
      uploadSegmentsToQdrant(clusteredSegments, collectionName);
      processing.progress(chunks.size(), chunks.size());
    } finally {
      cache.endCollectionUpdate(collectionName);
    }
  }

  private static HdbscanModel getModel(List<Example<ClusterID>> examples) {
    SimpleDataSourceProvenance provenance =
        new SimpleDataSourceProvenance("PDF-Embedding-Data", new ClusteringFactory());
    DataSource<ClusterID> source =
        new ListDataSource<>(examples, new ClusteringFactory(), provenance);
    // Create the dataset
    MutableDataset<ClusterID> dataset = new MutableDataset<>(source);

    // Create a neighbour query factory using Cosine distance
    NeighboursQueryFactory neighboursFactory =
        new NeighboursBruteForceFactory(new CosineDistance(), 4);

    // Create trainer
    HdbscanTrainer trainer =
        new HdbscanTrainer(
            3, // Minimum cluster size
            2, // Neighbors used to estimate density
            neighboursFactory // neighbours
            );

    // Train model
    return trainer.train(dataset);
  }

  private Map<String, JsonWithInt.Value> payload(ClusteredSegment segment) {
    Map<String, JsonWithInt.Value> payload = new HashMap<>();
    payload.put("chunk", ValueFactory.value(segment.chunk().text()));
    payload.put("source", ValueFactory.value(segment.chunk().source()));
    payload.put("chunk_index", ValueFactory.value(segment.id()));
    payload.put("cluster_id", ValueFactory.value(segment.clusterId()));
    if (segment.chunk().pageNumber() != null) {
      payload.put("page_number", ValueFactory.value(segment.chunk().pageNumber()));
    }
    return payload;
  }

  private void uploadSegmentsToQdrant(List<ClusteredSegment> segments, String collectionName)
      throws ExecutionException, InterruptedException {
    List<Points.PointStruct> points =
        segments.stream()
            .map(
                segment ->
                    Points.PointStruct.newBuilder()
                        .setId(PointIdFactory.id(segment.id()))
                        .setVectors(VectorsFactory.vectors(segment.embedding()))
                        .putAllPayload(payload(segment))
                        .build())
            .toList();

    if (!qdrantClient.collectionExistsAsync(collectionName).get()) {
      qdrantClient
          .createCollectionAsync(
              collectionName,
              Collections.VectorParams.newBuilder()
                  .setDistance(Collections.Distance.Cosine)
                  .setSize(segments.getFirst().embedding().length)
                  .build())
          .get();
    }
    qdrantClient
        .upsertAsync(
            Points.UpsertPoints.newBuilder()
                .setCollectionName(collectionName)
                .setWait(true)
                .addAllPoints(points)
                .build())
        .get();
    log.info("Indexed {} semantic chunks in {}", points.size(), collectionName);
  }
}
