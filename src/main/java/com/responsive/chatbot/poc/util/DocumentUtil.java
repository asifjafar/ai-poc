package com.responsive.chatbot.poc.util;

import static com.responsive.chatbot.poc.constants.AppConstant.*;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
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
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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

  record ClusteredSegment(long id, String text, float[] embedding, int clusterId) {}

  private final QdrantClient qdrantClient;
  private final OllamaEmbeddingModel embeddingModel;

  public DocumentUtil(QdrantClient qdrantClient, OllamaEmbeddingModel embeddingModel) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
  }

  @PostConstruct
  public void uploadFileToStore()
      throws IOException, ExecutionException, InterruptedException, TimeoutException {
    if (!policyAlreadyLoaded(CLAUSE_COLLECTION)) {
      loadPdf(CLAUSE_COLLECTION);
    }
    if (policyAlreadyLoaded(LEAVE_POLICY_TEXT)) {
      log.info("Policy collection already exists.");
      return;
    }

    var chunks = loadFile("leave_policy.text", 150, 30);

    List<TextSegment> segments = chunks.stream().map(TextSegment::from).toList();
    List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
    int dimension = embeddings.getFirst().vector().length;

    qdrantClient
        .createCollectionAsync(
            LEAVE_POLICY_TEXT,
            Collections.VectorParams.newBuilder()
                .setDistance(Collections.Distance.Cosine)
                .setSize(dimension)
                .build())
        .get();

    List<Points.PointStruct> points = new ArrayList<>();
    for (int i = 0; i < chunks.size(); i++) {
      float[] vector = embeddings.get(i).vector();

      Points.PointStruct point =
          Points.PointStruct.newBuilder()
              .setId(PointIdFactory.id(i + 1))
              .setVectors(VectorsFactory.vectors(vector))
              .putAllPayload(
                  Map.of(
                      "chunk", ValueFactory.value(chunks.get(i)),
                      "chunk_index", ValueFactory.value(i)))
              .build();

      points.add(point);
    }

    qdrantClient.upsertAsync(LEAVE_POLICY_TEXT, points).get(5, TimeUnit.SECONDS);
    log.info("Ingestion completed: " + points.size() + " chunks stored.");
  }

  public List<String> loadFile(String filename, int chunkSize, int overlap) throws IOException {
    ClassPathResource resource = new ClassPathResource(filename);
    String text = Files.readString(resource.getFile().toPath(), StandardCharsets.UTF_8);
    List<String> chunks = new ArrayList<>();
    int i = 0;
    while (i < text.length()) {
      int end = Math.min(i + chunkSize, text.length());
      chunks.add(text.substring(i, end));
      i += chunkSize - overlap;
    }
    return chunks;
  }

  private boolean policyAlreadyLoaded(String collectionName)
      throws ExecutionException, InterruptedException {
    return qdrantClient.collectionExistsAsync(collectionName).get();
  }

  private void loadPdf(String collectionName) throws ExecutionException, InterruptedException {
    String text = PDFUtil.extractText(collectionName);
    List<String> lines = PDFUtil.splitIntoParagraphs(text, 5, 9);
    List<TextSegment> segments = lines.stream().map(x -> TextSegment.from(clean(x))).toList();
    List<Embedding> embeddings = embeddingModel.embedAll(segments).content();

    List<Example<ClusterID>> examples = new ArrayList<>();

    for (Embedding embedding : embeddings) {
      float[] vector = embedding.vector();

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

    if (segments.size() != examples.size()) {
      throw new IllegalStateException("Mismatch between segments and examples!");
    }

    HdbscanModel model = getModel(examples);
    Map<Integer, List<String>> clusterToSentences = new HashMap<>();
    List<ClusteredSegment> clusteredSegments = new ArrayList<>();
    for (int i = 0; i < examples.size(); i++) {
      Example<ClusterID> ex = examples.get(i);
      ClusterID prediction = model.predict(ex).getOutput();
      int clusterId = prediction.getID();

      // Instead of lines.get(i), use segments.get(i) if available
      TextSegment segment = segments.get(i);
      float[] embedding =
          embeddings.get(i).vector(); // Only if segments and embeddings still aligned
      System.out.println("Index: " + i);
      System.out.println("Segment: " + segment.text());
      System.out.println("Cluster ID: " + clusterId);
      System.out.println("---");
      clusteredSegments.add(new ClusteredSegment(i, segment.text(), embedding, clusterId));
      clusterToSentences.computeIfAbsent(clusterId, k -> new ArrayList<>()).add(segment.text());
    }
    try {
      uploadSegmentsToQdrant(clusteredSegments, collectionName);
    } catch (IOException | TimeoutException e) {
      throw new RuntimeException(e);
    }
    log.info("completed " + collectionName + " processing. Uploaded to vector database.");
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
            1, // min clusters
            1, // The number of nearest-neighbors to use in the initial density approximation
            neighboursFactory // neighbours
            );

    // Train model
    return trainer.train(dataset);
  }

  public void uploadSegmentsToQdrant(List<ClusteredSegment> segments, String collectionName)
      throws IOException, ExecutionException, InterruptedException, TimeoutException {
    List<Points.PointStruct> points = new ArrayList<>();
    for (ClusteredSegment segment : segments) {
      Map<String, Object> payload =
          Map.of(
              "chunk", segment.text(),
              "cluster_id", segment.clusterId());

      Map<String, JsonWithInt.Value> grpcPayload = new HashMap<>();
      for (Map.Entry<String, Object> entry : payload.entrySet()) {
        grpcPayload.put(entry.getKey(), wrap(entry.getValue()));
      }
      Points.PointStruct point =
          Points.PointStruct.newBuilder()
              .setId(PointIdFactory.id(segment.id()))
              .setVectors(VectorsFactory.vectors(segment.embedding))
              .putAllPayload(grpcPayload)
              .build();

      points.add(point);
    }

    int dimension = segments.getFirst().embedding().length;

    // Step 2: Create collection if not exists
    qdrantClient
        .createCollectionAsync(
            collectionName,
            Collections.VectorParams.newBuilder()
                .setDistance(Collections.Distance.Cosine)
                .setSize(dimension)
                .build())
        .get();

    // Step 4: Upsert
    qdrantClient.upsertAsync(collectionName, points).get(5, TimeUnit.SECONDS);
    log.info("Clustered ingestion complete: " + points.size() + " segments stored.");
  }

  public static JsonWithInt.Value wrap(Object value) {
    JsonWithInt.Value.Builder builder = JsonWithInt.Value.newBuilder();
    switch (value) {
      case String s -> builder.setStringValue(s);
      case Integer i -> builder.setIntegerValue(i);
      case Float f -> builder.setDoubleValue(f);
      case Double d -> builder.setDoubleValue(d);
      case Boolean b -> builder.setBoolValue(b);
      case null, default ->
          throw new IllegalArgumentException("Unsupported payload value type: " + value.getClass());
    }
    return builder.build();
  }

  private static String clean(String s) {
    return s.replaceAll("\\s+", " ").trim();
  }
}
