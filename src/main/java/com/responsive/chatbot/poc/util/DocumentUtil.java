package com.responsive.chatbot.poc.util;

import static com.responsive.chatbot.poc.constants.AppConstant.COLLECTION;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.ValueFactory;
import io.qdrant.client.VectorsFactory;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.Points;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class DocumentUtil {
  private static final Logger log = LoggerFactory.getLogger(DocumentUtil.class);

  private final QdrantClient qdrantClient;
  private final OllamaEmbeddingModel embeddingModel;

  public DocumentUtil(QdrantClient qdrantClient, OllamaEmbeddingModel embeddingModel) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
  }

  @PostConstruct
  public void uploadFileToStore()
      throws IOException, ExecutionException, InterruptedException, TimeoutException {
    if (policyAlreadyLoaded()) {
      log.info("Policy collection already exists.");
      return;
    }

    var chunks = loadFile("leave_policy.text", 300, 50);

    List<TextSegment> segments = chunks.stream().map(TextSegment::from).toList();
    List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
    int dimension = embeddings.getFirst().vector().length;

    qdrantClient
        .createCollectionAsync(
            COLLECTION,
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

    qdrantClient.upsertAsync(COLLECTION, points).get(5, TimeUnit.SECONDS);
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

  private boolean policyAlreadyLoaded() throws ExecutionException, InterruptedException {
    return qdrantClient.collectionExistsAsync(COLLECTION).get();
  }
}
