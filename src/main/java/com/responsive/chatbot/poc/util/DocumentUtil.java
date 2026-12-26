package com.responsive.chatbot.poc.util;

import static com.responsive.chatbot.poc.constants.AppConstant.*;

import com.responsive.chatbot.poc.service.RagSemanticCache;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.ValueFactory;
import io.qdrant.client.VectorsFactory;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.JsonWithInt;
import io.qdrant.client.grpc.Points;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
public class DocumentUtil {
  private static final Logger log = LoggerFactory.getLogger(DocumentUtil.class);

  record SourceChunk(String text, String source, Integer pageNumber) {}

  record ClusteredSegment(long id, SourceChunk chunk, float[] embedding, int clusterId) {}

  private final QdrantClient qdrantClient;
  private final SemanticChunker chunker;
  private final RagSemanticCache cache;

  /** Initializes document ingestion with Qdrant and the semantic chunker. */
  public DocumentUtil(QdrantClient qdrantClient, SemanticChunker chunker, RagSemanticCache cache) {
    this.qdrantClient = qdrantClient;
    this.chunker = chunker;
    this.cache = cache;
  }

  /**
   * Indexes bundled documents into their Qdrant collections when those collections need population.
   */
  @PostConstruct
  public void uploadFileToStore() throws IOException, ExecutionException, InterruptedException {
    if (!collectionPopulated(CLAUSE_COLLECTION)) {
      List<SourceChunk> chunks = new ArrayList<>();
      for (var page : PDFUtil.extractPages(CLAUSE_PDF)) {
        for (String text : chunker.chunk(page.text())) {
          chunks.add(new SourceChunk(text, CLAUSE_PDF, page.pageNumber()));
        }
      }
      ingest(chunks, CLAUSE_COLLECTION);
    }
    if (!collectionPopulated(POLICY_COLLECTION)) {
      try (var input = new ClassPathResource(LEAVE_POLICY_TEXT).getInputStream()) {
        List<SourceChunk> chunks =
            chunker.chunk(new String(input.readAllBytes(), StandardCharsets.UTF_8)).stream()
                .map(text -> new SourceChunk(text, LEAVE_POLICY_TEXT, null))
                .toList();
        ingest(chunks, POLICY_COLLECTION);
      }
    }
  }

  private boolean collectionPopulated(String collectionName)
      throws ExecutionException, InterruptedException {
    return qdrantClient.collectionExistsAsync(collectionName).get()
        && qdrantClient.countAsync(collectionName).get() > 0;
  }

  private void ingest(List<SourceChunk> chunks, String collectionName)
      throws ExecutionException, InterruptedException {
    if (chunks.isEmpty()) {
      throw new IllegalStateException("No text to index for " + collectionName);
    }
    List<float[]> embeddings = chunker.embed(chunks.stream().map(SourceChunk::text).toList());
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

    // HDBSCAN needs enough points to estimate density. Label 0 represents noise.
    List<Integer> labels =
        examples.size() < 3
            ? java.util.Collections.nCopies(examples.size(), 0)
            : getModel(examples).getClusterLabels();
    List<ClusteredSegment> clusteredSegments = new ArrayList<>();
    for (int i = 0; i < chunks.size(); i++) {
      clusteredSegments.add(
          new ClusteredSegment(i + 1L, chunks.get(i), embeddings.get(i), labels.get(i)));
    }
    cache.beginCollectionUpdate(collectionName);
    try {
      uploadSegmentsToQdrant(clusteredSegments, collectionName);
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
