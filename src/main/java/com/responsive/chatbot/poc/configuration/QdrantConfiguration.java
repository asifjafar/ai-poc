package com.responsive.chatbot.poc.configuration;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QdrantConfiguration {

  @Bean
  public QdrantClient clientConfig() {
    QdrantGrpcClient grpc = QdrantGrpcClient.newBuilder("localhost", 6334, false).build();
    return new QdrantClient(grpc);
  }
}
