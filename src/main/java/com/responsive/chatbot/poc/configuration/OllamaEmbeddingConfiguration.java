package com.responsive.chatbot.poc.configuration;

import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OllamaEmbeddingConfiguration {
  @Bean
  public OllamaEmbeddingModel modelConfig() {
    return OllamaEmbeddingModel.builder()
        .baseUrl("http://localhost:11434")
        .modelName("nomic-embed-text") // or your preferred embedding model
        .build();
  }
}
