package com.responsive.chatbot.poc.service;

import static com.responsive.chatbot.poc.constants.AppConstant.COLLECTION;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Points;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class VectorStoreService {

  private static final Logger log = LoggerFactory.getLogger(VectorStoreService.class);
  private final QdrantClient qdrantClient;
  private final OllamaEmbeddingModel embeddingModel;

  public VectorStoreService(QdrantClient qdrantClient, OllamaEmbeddingModel embeddingModel) {
    this.qdrantClient = qdrantClient;
    this.embeddingModel = embeddingModel;
  }

  public List<String> searchVectorStore(String userInput) {
    try {
      log.info("Starting vector search for query: {}", userInput);

      Embedding queryEmbedding = embeddingModel.embed(userInput).content();
      log.debug("Generated embedding with {} dimensions", queryEmbedding.vector().length);

      Points.SearchPoints searchPoints =
          Points.SearchPoints.newBuilder()
              .setCollectionName(COLLECTION)
              .setLimit(5)
              .addAllVector(queryEmbedding.vectorAsList())
              .setWithPayload(Points.WithPayloadSelector.newBuilder().setEnable(true).build())
              .build();

      List<Points.ScoredPoint> points = qdrantClient.searchAsync(searchPoints).get();
      log.info("Received {} results from Qdrant", points.size());

      List<String> matchedChunks =
          points.stream().map(sp -> sp.getPayloadMap().get("chunk").getStringValue()).toList();

      log.debug("Matched Chunks: \n{}", String.join("\n---\n", matchedChunks));
      return matchedChunks;
    } catch (Exception e) {
      log.error(" Failed to perform vector search: {}", e.getMessage(), e);
    }
    return new ArrayList<>();
  }
}
